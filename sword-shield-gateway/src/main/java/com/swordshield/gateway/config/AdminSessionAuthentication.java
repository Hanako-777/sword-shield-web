package com.swordshield.gateway.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.swordshield.common.BusinessException;
import org.springframework.http.HttpMethod;
import com.swordshield.common.ErrorCode;
import java.time.Duration;
import java.util.List;
import org.springframework.core.codec.DecodingException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** 每次后台业务请求都向 Identity 确认会话与写请求的 CSRF 证明。 */
public final class AdminSessionAuthentication implements ReactiveAuthenticationManager {
    public static final String SESSION_COOKIE = "admin_session";
    public static final String CSRF_HEADER = "X-CSRF-Token";

    private final WebClient identity;

    AdminSessionAuthentication(WebClient identity) {
        this.identity = identity;
    }

    /** 从后台请求提取会话凭证和 Identity 校验所需的请求信息。 */
    Mono<Authentication> convert(ServerWebExchange exchange) {
        var request = exchange.getRequest();
        var cookie = request.getCookies().getFirst(SESSION_COOKIE);
        if (cookie == null || cookie.getValue().isBlank()) {
            return Mono.empty();
        }
        var credentials = new SessionCredentials(cookie.getValue(), request.getMethod().name(),
                request.getHeaders().getOrEmpty(CSRF_HEADER), request.getHeaders().getOrEmpty(HttpHeaders.ORIGIN));
        return Mono.just(new PreAuthenticatedAuthenticationToken(SESSION_COOKIE, credentials));
    }

    /** 用 Identity 返回的管理员身份建立本次请求的 Authentication。 */
    @Override
    public Mono<Authentication> authenticate(Authentication authentication) {
        var credentials = (SessionCredentials) authentication.getCredentials();

        // 1. 沿用原始方法校验会话，只传凭证和原请求方法，不转发业务请求体。
        return identity.method(HttpMethod.valueOf(credentials.method())).uri("/internal/admin/auth/verify")
                .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                .cookie(SESSION_COOKIE, credentials.sessionId())
                .headers(headers -> {
                    headers.addAll(CSRF_HEADER, credentials.csrf());
                    headers.addAll(HttpHeaders.ORIGIN, credentials.origin());
                })
                .exchangeToMono(response -> {
                    int status = response.statusCode().value();
                    if (status == 401) {
                        return Mono.error(new BadCredentialsException("后台会话无效"));
                    }
                    if (status == 403) {
                        return response.bodyToMono(Rejection.class)
                                .filter(problem -> problem.code() != null && problem.code().status == HttpStatus.FORBIDDEN)
                                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.BAD_GATEWAY)))
                                .flatMap(problem -> Mono.error(new SessionForbiddenException(problem.code())));
                    }
                    if (status != 200) {
                        return Mono.error(new BusinessException(ErrorCode.AUTH_SERVICE_UNAVAILABLE));
                    }

                    // 2. 成功只读取直出的管理员身份，空响应不能放行业务请求。
                    return response.bodyToMono(Identity.class)
                            .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.BAD_GATEWAY)))
                            .map(this::verifiedIdentity);
                })
                .timeout(Duration.ofSeconds(3))
                .onErrorMap(error -> error instanceof java.util.concurrent.TimeoutException
                                || error instanceof org.springframework.web.reactive.function.client.WebClientRequestException,
                        error -> new BusinessException(ErrorCode.AUTH_SERVICE_UNAVAILABLE))
                .onErrorMap(DecodingException.class,
                        error -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, null, error));
    }

    /** 根据校验结果创建已认证身份，或者保留 Identity 的拒绝状态。 */
    private Authentication verifiedIdentity(Identity admin) {
        if (admin.adminId() <= 0 || admin.roles() == null || admin.roles().isEmpty()
                || admin.roles().stream().anyMatch(role -> role == null || role.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
        if (!admin.roles().contains("ADMIN")) {
            throw new SessionForbiddenException(ErrorCode.PERMISSION_DENIED);
        }

        // 转发业务请求时只需要身份和角色，认证结果里不再保留 Cookie 或 CSRF 证明。
        return new PreAuthenticatedAuthenticationToken(admin, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Identity(long adminId, List<String> roles) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Rejection(ErrorCode code) {}

    private record SessionCredentials(String sessionId, String method, List<String> csrf, List<String> origin) {}

    static final class SessionForbiddenException extends AuthenticationException {
        private final ErrorCode reason;

        SessionForbiddenException(ErrorCode reason) {
            super("后台会话校验被拒绝");
            this.reason = reason;
        }

        ErrorCode reason() {
            return reason;
        }
    }
}
