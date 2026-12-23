package com.swordshield.user.config;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** Identity 的管理员会话仅在管理员认证接口及内部验权入口使用。 */
@Configuration(proxyBeanMethods = false)
public class AdminSecurityConfiguration {
    @Bean
    HttpSessionSecurityContextRepository adminSecurityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** 使用 Boot 自动配置的 Cookie 属性，并支持会话已过期时显式清除 Cookie。 */
    @Bean
    CookieHttpSessionIdResolver adminSessionIdResolver(CookieSerializer cookieSerializer) {
        var resolver = new CookieHttpSessionIdResolver();
        resolver.setCookieSerializer(cookieSerializer);
        return resolver;
    }

    @Bean
    SecurityContextLogoutHandler adminLogoutHandler(HttpSessionSecurityContextRepository repository) {
        var handler = new SecurityContextLogoutHandler();
        handler.setSecurityContextRepository(repository);
        return handler;
    }

    /** 登录和退出由 JSON Controller 处理，me 和 verify 需要已有认证身份。 */
    @Bean
    SecurityFilterChain adminSecurity(HttpSecurity http,
            HttpSessionSecurityContextRepository repository,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptions) throws Exception {
        return http
                .securityMatcher("/api/admin/auth/**", "/internal/admin/auth/verify")
                .securityContext(context -> context.securityContextRepository(repository))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // 登录已由网关严格校验来源；无认证身份的请求交给会话鉴权或幂等退出处理。
                .csrf(csrf -> csrf.ignoringRequestMatchers(
                        AntPathRequestMatcher.antMatcher(HttpMethod.POST, "/api/admin/auth/login"),
                        request -> SecurityContextHolder.getContext().getAuthentication() == null))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/api/admin/auth/login", "/api/admin/auth/logout").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) ->
                                exceptions.resolveException(request, response, null,
                                        new BusinessException(ErrorCode.ADMIN_SESSION_INVALID)))
                        .accessDeniedHandler((request, response, failure) ->
                                exceptions.resolveException(request, response, null,
                                        new BusinessException(ErrorCode.FORBIDDEN, failure instanceof CsrfException
                                                ? "请求校验失败，请刷新页面后重试" : ErrorCode.FORBIDDEN.message))))
                .build();
    }
}
