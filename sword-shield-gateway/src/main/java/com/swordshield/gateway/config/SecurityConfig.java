package com.swordshield.gateway.config;

import com.swordshield.common.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.loadbalancer.reactive.ReactorLoadBalancerExchangeFilterFunction;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.server.resource.BearerTokenErrorCodes;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.AuthenticationWebFilter;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.security.web.server.util.matcher.NegatedServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 网关安全配置类
 * 配置Spring Security WebFlux安全策略，包括JWT认证、路径权限控制等
 */
@Configuration
@EnableWebFluxSecurity
@EnableConfigurationProperties(GatewaySecurityProperties.class)
public class SecurityConfig {
    private static final String[] PUBLIC_CONTENT_READS = {
            "/api/content/materials", "/api/content/material",
            "/api/content/media", "/api/content/media/item", "/api/content/media/by-article"
    };

    private final GatewayErrorWebExceptionHandler errors;

    public SecurityConfig(GatewayErrorWebExceptionHandler errors) {
        this.errors = errors;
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
                return errors.writeError(exchange, forbidden.reason(), forbidden.getMessage());
            }
            return errors.writeError(exchange, ErrorCode.ADMIN_SESSION_INVALID);
        });

        // Identity 按内部 GET/POST 请求方法校验 CSRF，网关只使用它确认的身份。
        return apiSecurity(http, props)
                .securityMatcher(adminPaths)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(
                        (exchange, failure) -> errors.writeError(exchange, ErrorCode.ADMIN_SESSION_INVALID)))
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
        return apiSecurity(http, props)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(this::portalAuthenticationFailure))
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
                        .authenticationEntryPoint(this::portalAuthenticationFailure)
                        .jwt(Customizer.withDefaults()))
                .build();
    }

    /** 将框架的 Bearer 认证结果转换为统一错误响应。 */
    private Mono<Void> portalAuthenticationFailure(ServerWebExchange exchange, AuthenticationException failure) {
        if (failure instanceof OAuth2AuthenticationException oauth2) {
            String code = oauth2.getError().getErrorCode();
            if (BearerTokenErrorCodes.INVALID_REQUEST.equals(code)) {
                exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_request\"");
                return errors.writeError(exchange, ErrorCode.BAD_REQUEST);
            }
            if (BearerTokenErrorCodes.INVALID_TOKEN.equals(code)) {
                // 阶段 7 凭此错误码确认请求尚未转发，可以在刷新成功后重发一次。
                exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
                return errors.writeError(exchange, ErrorCode.ACCESS_TOKEN_INVALID);
            }
        }
        exchange.getResponse().getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return errors.writeError(exchange, ErrorCode.UNAUTHORIZED);
    }

    /** 为 JSON API 禁用浏览器登录流程，网关不创建或保存会话。 */
    private ServerHttpSecurity apiSecurity(ServerHttpSecurity http, GatewaySecurityProperties props) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .addFilterAt(new OriginCheckFilter(props.getAllowedOrigins()), SecurityWebFiltersOrder.CSRF)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((exchange, failure) -> errors.writeError(exchange, ErrorCode.UNAUTHORIZED))
                        .accessDeniedHandler((exchange, failure) -> errors.writeError(exchange, ErrorCode.FORBIDDEN)));
    }

    /** 使用固定公钥创建 JWT 解码器，复用框架的签名、时间和声明验证。 */
    @Bean
    public ReactiveJwtDecoder reactiveJwtDecoder(@Value("${app.jwt.public-key-location}") Resource publicKeyFile,
                                                 @Value("${app.jwt.issuer}") String issuer,
                                                 @Value("${app.jwt.audience}") String audience) throws IOException {
        // 1. 只使用配置的 RSA 公钥和 RS256 算法进行验签。
        NimbusReactiveJwtDecoder decoder;
        try (var publicKey = publicKeyFile.getInputStream()) {
            decoder = NimbusReactiveJwtDecoder.withPublicKey(RsaKeyConverters.x509().convert(publicKey))
                    .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        }

        // 2. 保留框架默认时间校验（允许 60 秒时钟偏差），并要求前台受众、有效期和合法用户 ID。
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD, audiences -> audiences != null && audiences.contains(audience)),
                new JwtClaimValidator<Instant>(JwtClaimNames.EXP, Objects::nonNull),
                new JwtClaimValidator<Instant>(JwtClaimNames.IAT, Objects::nonNull),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, SecurityConfig::isPositiveUserId)));
        return decoder;
    }

    /** 当前用户 ID 必须是数据库使用的正整数 Long。 */
    private static boolean isPositiveUserId(String subject) {
        try {
            long userId = Long.parseLong(subject);
            return userId > 0 && Long.toString(userId).equals(subject);
        } catch (NumberFormatException exception) {
            return false;
        }
    }
}
