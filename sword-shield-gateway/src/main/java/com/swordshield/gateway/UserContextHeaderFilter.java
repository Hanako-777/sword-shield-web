package com.swordshield.gateway;

import com.swordshield.gateway.config.AdminSessionAuthentication;
import java.util.Arrays;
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
     * 用户ID请求头名称
     */
    public static final String HEADER_USER_ID = "X-User-Id";

    /**
     * 管理员ID请求头名称
     */
    public static final String HEADER_ADMIN_ID = "X-Admin-Id";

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

    /** 转发前只写入网关确认的身份，并让凭证停留在实际消费它的认证入口。 */
    private ServerWebExchange withTrustedHeaders(ServerWebExchange exchange, Authentication auth) {
        Route route = exchange.getRequiredAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        ServerHttpRequest request = exchange.getRequest().mutate().headers(headers -> {
            // 1. 清理外部身份头，从 Spring Security 的认证结果重建。
            headers.remove("X-Auth-Subject");
            headers.remove("X-Auth-Verified");
            headers.remove(HEADER_USER_ID);
            headers.remove(HEADER_ADMIN_ID);
            headers.remove(HEADER_ADMIN_ROLES);
            if (auth != null && auth.getPrincipal() instanceof AdminSessionAuthentication.Identity admin) {
                headers.set(HEADER_ADMIN_ID, admin.adminId());
                headers.set(HEADER_ADMIN_ROLES, String.join(",", admin.roles()));
            } else if (auth instanceof JwtAuthenticationToken jwtAuth) {
                headers.set(HEADER_USER_ID, jwtAuth.getToken().getSubject());
            }

            // 2. 仅向实际使用 Cookie 的 Identity 入口转发对应凭证。
            headers.remove(HttpHeaders.AUTHORIZATION);
            if ("admin-auth".equals(route.getId())) {
                keepCookie(headers, AdminSessionAuthentication.SESSION_COOKIE);
                if (!"/api/admin/auth/logout".equals(path)) {
                    headers.remove(AdminSessionAuthentication.CSRF_HEADER);
                }
            } else {
                headers.remove(AdminSessionAuthentication.CSRF_HEADER);
                if ("/api/user/auth/refresh".equals(path) || "/api/user/auth/logout".equals(path)) {
                    keepCookie(headers, "refresh_token");
                } else {
                    headers.remove(HttpHeaders.COOKIE);
                }
            }
        }).build();
        return exchange.mutate().request(request).build();
    }

    private static void keepCookie(HttpHeaders headers, String name) {
        var cookie = headers.getOrEmpty(HttpHeaders.COOKIE).stream()
                .flatMap(value -> Arrays.stream(value.split(";")))
                .map(String::strip)
                .filter(value -> value.startsWith(name + "="))
                .findFirst();
        headers.remove(HttpHeaders.COOKIE);
        cookie.ifPresent(value -> headers.set(HttpHeaders.COOKIE, value));
    }

    @Override
    public int getOrder() {
        return -50;
    }
}
