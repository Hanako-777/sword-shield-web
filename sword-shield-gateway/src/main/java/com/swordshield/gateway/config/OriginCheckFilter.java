package com.swordshield.gateway.config;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.server.csrf.CsrfWebFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** 对浏览器的 API 写请求执行统一的来源白名单检查。 */
final class OriginCheckFilter implements WebFilter {
    private final CorsConfiguration origins = new CorsConfiguration();

    OriginCheckFilter(List<String> allowedOrigins) {
        // 配置的是完整的 HTTP(S) Origin，不能使用通配符或 URL 路径。
        origins.setAllowedOrigins(allowedOrigins.stream()
                .map(value -> Objects.requireNonNull(originOf(value, true), "Invalid allowed origin: " + value))
                .toList());
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var request = exchange.getRequest();
        String path = request.getPath().pathWithinApplication().value();

        // 1. 只检查 API；支付回调由服务商发起，不属于浏览器来源检查。
        if (!path.startsWith("/api/") ||
                (HttpMethod.POST.equals(request.getMethod()) && "/api/payment/callback/mock".equals(path))) {
            return chain.filter(exchange);
        }

        return CsrfWebFilter.DEFAULT_CSRF_MATCHER.matches(exchange).flatMap(match -> {
            // 2. 复用 Spring Security 对安全 HTTP 方法的判断。
            if (!match.isMatch()) {
                return chain.filter(exchange);
            }

            // 3. Origin 存在时必须可信；只有缺少 Origin 才使用 Referer。
            HttpHeaders headers = request.getHeaders();
            List<String> origin = headers.get(HttpHeaders.ORIGIN);
            List<String> source = origin != null ? origin : headers.get(HttpHeaders.REFERER);
            String candidate = source != null && source.size() == 1
                    ? originOf(source.get(0), origin != null) : null;

            if (candidate == null || origins.checkOrigin(candidate) == null) {
                return Mono.error(new BusinessException(ErrorCode.FORBIDDEN, "请求来源不可信"));
            }
            return chain.filter(exchange);
        });
    }

    /** 提取并规范化 scheme、host、port；Origin 本身禁止带路径、查询和片段。 */
    private static String originOf(String value, boolean originHeader) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getUserInfo() != null ||
                    !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) ||
                    uri.getPort() > 65535) {
                return null;
            }
            if (originHeader && (!uri.getRawPath().isEmpty() ||
                    uri.getRawQuery() != null || uri.getRawFragment() != null)) {
                return null;
            }

            int port = uri.getPort();
            if ((scheme.equalsIgnoreCase("http") && port == 80) ||
                    (scheme.equalsIgnoreCase("https") && port == 443)) {
                port = -1;
            }
            return new URI(scheme.toLowerCase(Locale.ROOT), null, uri.getHost().toLowerCase(Locale.ROOT),
                    port, null, null, null).toString();
        } catch (URISyntaxException exception) {
            return null;
        }
    }
}
