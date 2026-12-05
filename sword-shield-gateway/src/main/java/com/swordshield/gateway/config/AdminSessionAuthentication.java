package com.swordshield.gateway.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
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

        // 1. 固定用 POST 校验会话，只传凭证和原请求方法，不转发业务请求体。
        return identity.post().uri("/internal/admin/session/validate")
                .accept(MediaType.APPLICATION_JSON)
                .cookie(SESSION_COOKIE, credentials.sessionId())
                .header("X-Original-Method", credentials.method())
                .headers(headers -> {
                    headers.addAll(CSRF_HEADER, credentials.csrf());
                    headers.addAll(HttpHeaders.ORIGIN, credentials.origin());
                })
                .exchangeToMono(response -> {
                    int status = response.statusCode().value();
                    if (status == 401) {
                        return Mono.error(rejection(status));
                    }
                    if (status == 403) {
                        // 禁用账号和普通拒绝共用 403，保留 Identity 提供的原因供前端判断。
                        return response.bodyToMono(JsonNode.class)
                                .map(body -> new SessionForbiddenException(body.path("data").path("reason").textValue()))
                                .defaultIfEmpty(new SessionForbiddenException(null))
                                .flatMap(Mono::error);
                    }
                    if (status != 200) {
                        return Mono.error(new ResponseStatusException(
                                status == 503 ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY));
                    }

                    // 2. HTTP 200 时继续检查业务码和身份。Identity 的通用错误处理会在 JSON 中返回 401 或 403。
                    return response.bodyToMono(ValidationResponse.class)
                            .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.BAD_GATEWAY)))
                            .map(this::verifiedIdentity);
                })
                .timeout(Duration.ofSeconds(3))
                .onErrorMap(DecodingException.class,
                        error -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, null, error));
    }

    /** 根据校验结果创建已认证身份，或者保留 Identity 的拒绝状态。 */
    private Authentication verifiedIdentity(ValidationResponse response) {
        if (Integer.valueOf(401).equals(response.code()) || Integer.valueOf(403).equals(response.code())) {
            throw rejection(response.code());
        }
        Identity admin = response.data();
        if (!Integer.valueOf(ErrorCode.OK.code).equals(response.code()) || admin == null
                || admin.adminId() <= 0 || admin.roles() == null || admin.roles().isEmpty()
                || admin.roles().stream().anyMatch(role -> role == null || role.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
        if (!admin.roles().contains("ADMIN")) {
            throw new SessionForbiddenException(null);
        }

        // 转发业务请求时只需要身份和角色，认证结果里不再保留 Cookie 或 CSRF 证明。
        return new PreAuthenticatedAuthenticationToken(admin, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    /** 将认证失败交给网关安全链的 JSON 响应处理。 */
    private static AuthenticationException rejection(int code) {
        return code == 403 ? new SessionForbiddenException(null) : new BadCredentialsException("后台会话无效");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Identity(long adminId, List<String> roles) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ValidationResponse(Integer code, Identity data) {}

    private record SessionCredentials(String sessionId, String method, List<String> csrf, List<String> origin) {}

    static final class SessionForbiddenException extends AuthenticationException {
        private final String reason;

        SessionForbiddenException(String reason) {
            super("后台会话校验被拒绝");
            this.reason = reason;
        }

        String reason() {
            return reason;
        }
    }
}
