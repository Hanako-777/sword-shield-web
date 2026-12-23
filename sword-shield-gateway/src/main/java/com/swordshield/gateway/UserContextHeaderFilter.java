package com.swordshield.gateway;

import com.swordshield.gateway.config.AdminSessionAuthentication;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** 根据 Spring Security 确认的身份构造业务服务所需的请求头。 */
@Component
public class UserContextHeaderFilter implements GlobalFilter, Ordered {
    /**
     * 认证主体请求头名称
     */
    public static final String HEADER_AUTH_SUBJECT = "X-Auth-Subject";

    /**
     * 用户ID请求头名称
     */
    public static final String HEADER_USER_ID = "X-User-Id";

    /**
     * 管理员ID请求头名称
     */
    public static final String HEADER_ADMIN_ID = "X-Admin-Id";

    /**
     * 认证验证状态请求头名称
     */
    public static final String HEADER_AUTH_VERIFIED = "X-Auth-Verified";

    private static final String HEADER_ADMIN_ROLES = "X-Admin-Roles";

    /** 清理外部请求头，构造可信转发请求，然后执行一次下游链。 */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        // 1. 先选定请求，再运行下游链。下游返回的 Mono<Void> 完成时也没有值。
        return exchange.<Authentication>getPrincipal()
                .map(auth -> withTrustedHeaders(exchange, auth))
                .switchIfEmpty(Mono.fromSupplier(() -> withTrustedHeaders(exchange, null)))
                .flatMap(chain::filter);
    }

    /** 根据当前身份写入兼容头，后台认证入口保留由 Identity 消费的 Cookie。 */
    private ServerWebExchange withTrustedHeaders(ServerWebExchange exchange, Authentication auth) {
        Route route = exchange.getRequiredAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        ServerHttpRequest request = exchange.getRequest().mutate().headers(headers -> {
            // 1. 清除客户端送来的身份，再按网关确认的结果写入下游所用字段。
            headers.remove(HEADER_AUTH_SUBJECT);
            headers.remove(HEADER_USER_ID);
            headers.remove(HEADER_ADMIN_ID);
            headers.remove(HEADER_ADMIN_ROLES);
            headers.remove(HEADER_AUTH_VERIFIED);

            if (auth != null && auth.getPrincipal() instanceof AdminSessionAuthentication.Identity admin) {
                String adminId = admin.adminId();
                headers.set(HEADER_ADMIN_ID, adminId);
                headers.set(HEADER_ADMIN_ROLES, String.join(",", admin.roles()));
                headers.set(HEADER_USER_ID, adminId);
                // 旧业务模块通过 admin_<id> 识别后台操作者。
                headers.set(HEADER_AUTH_SUBJECT, "admin_" + adminId);
                headers.set(HEADER_AUTH_VERIFIED, "gateway");
                headers.remove(HttpHeaders.COOKIE);
                headers.remove(HttpHeaders.AUTHORIZATION);
                headers.remove(AdminSessionAuthentication.CSRF_HEADER);
            } else if (auth instanceof JwtAuthenticationToken jwtAuth && jwtAuth.getToken().getSubject() != null) {
                String subject = jwtAuth.getToken().getSubject();
                headers.set(HEADER_USER_ID, subject);
                headers.set(HEADER_AUTH_SUBJECT, subject);
                headers.set(HEADER_AUTH_VERIFIED, "gateway");
                headers.remove(HttpHeaders.AUTHORIZATION);
            }

            // 2. 前台和公开路由继续接收自己的 Cookie，后台会话只交给 Identity 的认证路由。
            if (!"admin-auth".equals(route.getId())) {
                removeCookie(headers, AdminSessionAuthentication.SESSION_COOKIE);
            } else {
                headers.remove(HttpHeaders.AUTHORIZATION);
            }
            // 3. RT 只交给用户认证接口。
            if (!exchange.getRequest().getPath().pathWithinApplication().value().startsWith("/api/user/auth/")) {
                removeCookie(headers, "refresh_token");
            }
        }).build();
        return exchange.mutate().request(request).build();
    }

    /** 从原始 Cookie 头中移除指定凭证，保留其余 Cookie。 */
    private static void removeCookie(HttpHeaders headers, String name) {
        var kept = headers.getOrEmpty(HttpHeaders.COOKIE).stream()
                .flatMap(value -> Arrays.stream(value.split(";")))
                .map(String::strip)
                .filter(value -> !value.isEmpty() && !value.startsWith(name + "="))
                .collect(Collectors.joining("; "));
        headers.remove(HttpHeaders.COOKIE);
        if (!kept.isEmpty()) {
            headers.set(HttpHeaders.COOKIE, kept);
        }
    }

    /** 身份头在网关转发请求之前构造。 */
    @Override
    public int getOrder() {
        return -50;
    }
}
