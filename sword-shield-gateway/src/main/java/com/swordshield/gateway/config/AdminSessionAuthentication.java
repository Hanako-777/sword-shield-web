package com.swordshield.gateway.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.swordshield.common.ErrorCode;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.codec.DecodingException;
import org.springframework.web.reactive.function.UnsupportedMediaTypeException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.web.server.csrf.CsrfWebFilter;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** 每次后台业务请求都向 Identity 确认会话与写请求的 CSRF 证明。 */
public final class AdminSessionAuthentication implements ReactiveAuthenticationManager {
    private static final Logger log = LoggerFactory.getLogger(AdminSessionAuthentication.class);

    public static final String SESSION_COOKIE = "admin_session";
    public static final String CSRF_HEADER = "X-CSRF-Token";

    private final WebClient identity;

    AdminSessionAuthentication(WebClient identity) {
        this.identity = identity;
    }

    /**
     * 从后台请求提取会话凭证和 Identity 校验所需的请求信息。
     *
     * @param exchange 当前网关请求上下文
     * @return 提取出的预认证凭证；无会话 Cookie 时返回空 Mono
     */
    Mono<Authentication> convert(ServerWebExchange exchange) {
        var request = exchange.getRequest();
        var cookie = request.getCookies().getFirst(SESSION_COOKIE);
        if (cookie == null || cookie.getValue().isBlank()) {
            return Mono.empty();
        }
        // 安全方法通过 GET 校验身份，写请求通过 POST 同时校验 CSRF。
        return CsrfWebFilter.DEFAULT_CSRF_MATCHER.matches(exchange).map(match -> {
            HttpMethod method = match.isMatch() ? HttpMethod.POST : HttpMethod.GET;
            var credentials = new SessionCredentials(cookie.getValue(), method,
                    request.getHeaders().getOrEmpty(CSRF_HEADER));
            return new PreAuthenticatedAuthenticationToken(SESSION_COOKIE, credentials);
        });
    }

    /**
     * 向 Identity 校验管理员会话与写请求 CSRF，并根据结果构造本次请求的 Authentication。
     *
     * @param authentication 包含会话凭证的待认证对象
     * @return 认证通过后的管理员身份；失败时发出对应认证异常或网关异常
     */
    @Override
    public Mono<Authentication> authenticate(Authentication authentication) {
        var credentials = (SessionCredentials) authentication.getCredentials();

        // 1. 按安全方法分类调用内部校验接口，只传会话凭证与 CSRF 头，不转发业务请求体。
        return identity.method(credentials.method()).uri("/internal/admin/auth/verify")
                .accept(MediaType.APPLICATION_JSON)
                .cookie(SESSION_COOKIE, credentials.sessionId())
                .headers(headers -> headers.addAll(CSRF_HEADER, credentials.csrf()))
                .exchangeToMono(response -> {
                    int status = response.statusCode().value();
                    if (status == 401) {
                        return Mono.error(new BadCredentialsException("后台会话无效"));
                    }
                    if (status == 403) {
                        return response.bodyToMono(Rejection.class)
                                .filter(problem -> problem.code() != null && problem.code().status == HttpStatus.FORBIDDEN
                                        && problem.message() != null && !problem.message().isBlank())
                                .switchIfEmpty(Mono.defer(() -> {
                                    log.warn("Identity 内部认证 403 响应不符合契约: method={}", credentials.method());
                                    return Mono.error(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
                                }))
                                .flatMap(problem -> Mono.error(new SessionForbiddenException(problem.code(), problem.message())));
                    }
                    if (status == 500 || status == 503) {
                        // 保留上游内部错误和服务不可用的区别，对外提示由网关按状态生成。
                        return Mono.error(new ResponseStatusException(response.statusCode()));
                    }
                    if (status != 200) {
                        // 非预期状态（如 400/404/405）属于上游契约或内部故障，归类为 502，避免误导为认证依赖不可用。
                        log.warn("Identity 内部认证返回非预期状态: method={}, status={}", credentials.method(), status);
                        return Mono.error(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
                    }

                    // 2. 成功响应仅读取直出的管理员身份，空正文或结构非法均拒绝放行业务请求。
                    return response.bodyToMono(Identity.class)
                            .switchIfEmpty(Mono.defer(() -> {
                                log.warn("Identity 内部认证返回空正文: method={}", credentials.method());
                                return Mono.error(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
                            }))
                            .map(admin -> verifiedIdentity(admin, credentials.method().name()));
                })
                .timeout(Duration.ofSeconds(3))
                .onErrorMap(error -> error instanceof DecodingException || error instanceof UnsupportedMediaTypeException,
                        error -> {
                            log.warn("Identity 内部认证响应反序列化失败: method={}", credentials.method());
                            return new ResponseStatusException(HttpStatus.BAD_GATEWAY, null, error);
                        });
    }

    /**
     * 校验内部认证返回的管理员身份与角色，合法时创建本次请求的已认证令牌。
     *
     * @param admin  Identity 返回的管理员身份对象
     * @param method 原始业务请求方法（仅用于非敏感告警日志）
     * @return 已认证的管理员 Authentication
     */
    private Authentication verifiedIdentity(Identity admin, String method) {
        // 1. 网关入口一次性校验管理员 ID（正整数字符串）与非空角色列表，不合法则视为契约异常。
        if (!isPositiveAdminId(admin.adminId()) || admin.roles() == null || admin.roles().isEmpty()
                || admin.roles().stream().anyMatch(role -> role == null || role.isBlank())) {
            log.warn("Identity 内部认证返回非法管理员身份结构: method={}", method);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }

        // 2. 确认当前账号仍具备 ADMIN 角色。
        if (!admin.roles().contains("ADMIN")) {
            throw new SessionForbiddenException(ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN.message);
        }

        // 转发业务请求时只需要身份和角色，认证结果里不再保留 Cookie 或 CSRF 证明。
        return new PreAuthenticatedAuthenticationToken(admin, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    /**
     * 校验字符串形式的管理员 ID 是否为规范的正整数（不含空白、符号和前导零）。
     *
     * @param adminId 内部认证返回的字符串管理员 ID
     * @return 合法正整数字符串返回 true，否则返回 false
     */
    // 契约对外使用字符串 ID，但业务侧仍要求正整数 ID，拒绝非法字符避免脏值写入下游身份头。
    private static boolean isPositiveAdminId(String adminId) {
        if (adminId == null || adminId.isEmpty() || adminId.charAt(0) == '0') {
            return false;
        }
        for (int i = 0; i < adminId.length(); i++) {
            char c = adminId.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            return Long.parseLong(adminId) > 0;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Identity(String adminId, List<String> roles) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Rejection(ErrorCode code, String message) {}

    private record SessionCredentials(String sessionId, HttpMethod method, List<String> csrf) {}

    static final class SessionForbiddenException extends AuthenticationException {
        private final ErrorCode reason;

        SessionForbiddenException(ErrorCode reason, String message) {
            super(message);
            this.reason = reason;
        }

        ErrorCode reason() {
            return reason;
        }
    }
}
