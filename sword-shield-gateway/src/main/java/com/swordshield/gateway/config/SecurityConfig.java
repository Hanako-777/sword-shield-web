package com.swordshield.gateway.config;

import com.swordshield.common.Response;
import com.swordshield.common.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.loadbalancer.reactive.ReactorLoadBalancerExchangeFilterFunction;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.web.server.authentication.AuthenticationWebFilter;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.security.web.server.util.matcher.NegatedServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 网关安全配置类
 * 配置Spring Security WebFlux安全策略，包括JWT认证、路径权限控制等
 */
@Configuration
@EnableWebFluxSecurity
@EnableConfigurationProperties(GatewaySecurityProperties.class)
public class SecurityConfig {
    private static final String DEFAULT_SECRET = "swordshield-dev-secret-change-me";
    private static final String ADMIN_PREFIX = "admin_";
    private static final String[] PUBLIC_CONTENT_READS = {
            "/api/content/materials", "/api/content/material",
            "/api/content/media", "/api/content/media/item", "/api/content/media/by-article"
    };

    private final ObjectMapper objectMapper;

    public SecurityConfig(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 后台业务请求使用 Identity 会话，后台认证端点由 Identity 直接处理。 */
    @Bean
    @Order(1)
    public SecurityWebFilterChain adminSecurityWebFilterChain(ServerHttpSecurity http, GatewaySecurityProperties props,
            WebClient.Builder webClient, ReactorLoadBalancerExchangeFilterFunction loadBalancer) {
        // 1. 先选中后台路径，资料和媒体的旧写入口也纳入本链。
        var adminPaths = ServerWebExchangeMatchers.matchers(
                ServerWebExchangeMatchers.pathMatchers(props.getAdminPaths().toArray(String[]::new)),
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.POST, "/api/content/material", "/api/content/media"),
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.DELETE, "/api/content/material/**", "/api/content/media/**"));
        var identityEndpoints = ServerWebExchangeMatchers.matchers(
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.POST, "/api/admin/auth/login", "/api/admin/auth/logout"),
                ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET, "/api/admin/auth/me"));

        // 2. 业务请求向 Identity 校验会话，登录、会话查询和退出走 Identity 原有处理。
        var manager = new AdminSessionAuthentication(webClient.clone().filter(loadBalancer)
                .baseUrl("http://sword-shield-identity").build());
        var adminAuthentication = new AuthenticationWebFilter(manager);
        adminAuthentication.setServerAuthenticationConverter(manager::convert);
        adminAuthentication.setRequiresAuthenticationMatcher(new NegatedServerWebExchangeMatcher(identityEndpoints));
        adminAuthentication.setAuthenticationFailureHandler((filterExchange, failure) -> {
            var exchange = filterExchange.getExchange();
            if (failure instanceof AdminSessionAuthentication.SessionForbiddenException forbidden) {
                return writeForbidden(exchange, forbidden.reason());
            }
            return jsonAuthEntryPoint().commence(exchange, failure);
        });

        // Identity 按原始请求方法校验 CSRF，网关只使用它确认的身份。
        return apiSecurity(http)
                .securityMatcher(adminPaths)
                .addFilterAt(adminAuthentication, SecurityWebFiltersOrder.AUTHENTICATION)
                .authorizeExchange(exchanges -> exchanges
                        .matchers(identityEndpoints).permitAll()
                        .anyExchange().hasRole("ADMIN"))
                .build();
    }

    /** 其余请求按前台公开规则与 JWT 验证处理。 */
    @Bean
    @Order(2)
    public SecurityWebFilterChain portalSecurityWebFilterChain(ServerHttpSecurity http, GatewaySecurityProperties props) {
        return apiSecurity(http)
                .authorizeExchange(exchanges -> {
                    exchanges.pathMatchers("/internal/**").denyAll();
                    exchanges.pathMatchers(HttpMethod.GET, PUBLIC_CONTENT_READS).permitAll();
                    exchanges.pathMatchers(HttpMethod.HEAD, PUBLIC_CONTENT_READS).permitAll();

                    // 这里是后台链外的请求。资料和媒体只开放上面列出的读取方法。
                    exchanges.pathMatchers("/api/content/material", "/api/content/material/**",
                            "/api/content/materials", "/api/content/media/**").denyAll();
                    if (!props.getPermitAll().isEmpty()) {
                        exchanges.pathMatchers(props.getPermitAll().toArray(String[]::new)).permitAll();
                    }
                    exchanges.anyExchange().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(jsonAuthEntryPoint())
                        .jwt(Customizer.withDefaults()))
                .build();
    }

    /** 为 JSON API 禁用浏览器登录流程，网关不创建或保存会话。 */
    private ServerHttpSecurity apiSecurity(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonAuthEntryPoint())
                        .accessDeniedHandler(jsonAccessDeniedHandler()));
    }

    /**
     * 创建JWT解码器
     * 根据配置的密钥创建NimbusReactiveJwtDecoder，用于解码和验证JWT令牌
     *
     * @param jwtSecretProperty JWT密钥配置属性
     * @return JWT解码器
     */
    @Bean
    public ReactiveJwtDecoder reactiveJwtDecoder(@Value("${jwt.secret:}") String jwtSecretProperty) {
        String secret = resolveSecret(jwtSecretProperty);
        if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("jwt.secret/JWT_SECRET must be at least 32 bytes for HS256");
        }
        SecretKey key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withSecretKey(key).build();
        // 旧后台 JWT 曾用同一密钥签发，前台链需要明确拒绝这些仍在有效期内的令牌。
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefault(), jwt ->
                jwt.getSubject() != null && jwt.getSubject().startsWith(ADMIN_PREFIX)
                        ? OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))
                        : OAuth2TokenValidatorResult.success()));
        return decoder;
    }

    /**
     * 解析JWT密钥
     * 按优先级从配置属性、环境变量、系统属性中获取JWT密钥，如果都未配置则使用默认密钥
     *
     * @param jwtSecretProperty JWT密钥配置属性
     * @return 解析后的密钥
     */
    private String resolveSecret(String jwtSecretProperty) {
        if (StringUtils.hasText(jwtSecretProperty)) {
            return jwtSecretProperty.trim();
        }
        String env = System.getenv("JWT_SECRET");
        if (StringUtils.hasText(env)) {
            return env.trim();
        }
        String prop = System.getProperty("jwt.secret");
        if (StringUtils.hasText(prop)) {
            return prop.trim();
        }
        return DEFAULT_SECRET;
    }

    /**
     * 创建JSON认证入口点
     * 当用户未认证时返回JSON格式的错误响应
     *
     * @return 认证入口点处理器
     */
    private ServerAuthenticationEntryPoint jsonAuthEntryPoint() {
        return (exchange, ex) -> writeJson(exchange, HttpStatus.UNAUTHORIZED, Response.error(ErrorCode.UNAUTHORIZED, "未登录，请先登录"));
    }

    /**
     * 创建JSON访问拒绝处理器
     * 当用户无权限访问时返回JSON格式的错误响应
     *
     * @return 访问拒绝处理器
     */
    private ServerAccessDeniedHandler jsonAccessDeniedHandler() {
        return (exchange, ex) -> writeForbidden(exchange, null);
    }

    /** 生成禁止访问响应，并在会话校验提供原因时交给管理端处理。 */
    private Mono<Void> writeForbidden(ServerWebExchange exchange, String reason) {
        var body = Response.<Map<String, String>>error(ErrorCode.FORBIDDEN, "无权限访问");
        if (reason != null) {
            body.setData(Map.of("reason", reason));
        }
        return writeJson(exchange, HttpStatus.FORBIDDEN, body);
    }

    /**
     * 将对象写入响应
     * 将指定对象序列化为JSON并写入HTTP响应
     *
     * @param exchange 服务器Web交换对象
     * @param status HTTP状态码
     * @param body 响应体对象
     * @return Mono<Void> 异步操作结果
     */
    private Mono<Void> writeJson(ServerWebExchange exchange, HttpStatus status, Object body) {
        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(body);
        } catch (Exception e) {
            exchange.getResponse().setStatusCode(status);
            return exchange.getResponse().setComplete();
        }
        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        exchange.getResponse().getHeaders().setContentLength(bytes.length);
        return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
    }
}
