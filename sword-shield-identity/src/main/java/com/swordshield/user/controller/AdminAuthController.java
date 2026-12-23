package com.swordshield.user.controller;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import com.swordshield.user.domain.AdminUser;
import com.swordshield.user.dto.AdminLoginRequest;
import com.swordshield.user.service.AdminAuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

@RestController
@Tag(name = "管理员认证", description = "后台登录、会话校验与登出")
public class AdminAuthController {
    private static final List<String> ADMIN_ROLES = List.of("ADMIN");

    private final AdminAuthService authService;
    private final HttpSessionSecurityContextRepository securityContextRepository;
    private final HttpSessionCsrfTokenRepository csrfTokenRepository;
    private final SecurityContextLogoutHandler logoutHandler;
    private final CookieHttpSessionIdResolver sessionIdResolver;

    public AdminAuthController(AdminAuthService authService,
            HttpSessionSecurityContextRepository securityContextRepository,
            HttpSessionCsrfTokenRepository csrfTokenRepository,
            SecurityContextLogoutHandler logoutHandler,
            CookieHttpSessionIdResolver sessionIdResolver) {
        this.authService = authService;
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
        this.logoutHandler = logoutHandler;
        this.sessionIdResolver = sessionIdResolver;
    }

    @PostMapping("/api/admin/auth/login")
    @Operation(summary = "管理员登录", description = "验证账号密码，创建新的管理员会话")
    public ResponseEntity<AdminSessionResponse> login(@Valid @RequestBody AdminLoginRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        // 1. 凭证验证通过后才创建会话。
        AdminUser admin = authService.authenticate(body.getUsername().toLowerCase(Locale.ROOT),
                body.getPassword(), request.getRemoteAddr());

        // 2. 销毁当前浏览器旧会话，登录成功时获得新的 SessionId。
        HttpSession oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }
        request.getSession(true);

        // 3. 将本次认证身份持久化到 Spring Session。
        // 自定义 JSON 登录 Controller 必须显式保存 SecurityContext。
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(admin.getId(), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);

        // 4. 返回会话摘要和与新会话绑定的 CSRF Token。
        CsrfToken csrf = csrfTokenRepository.generateToken(request);
        csrfTokenRepository.saveToken(csrf, request, response);
        return sessionResponse(admin, csrf);
    }

    @GetMapping("/api/admin/auth/me")
    @Operation(summary = "获取当前管理员信息", description = "恢复已有会话并返回当前账号信息")
    public ResponseEntity<AdminSessionResponse> me(@AuthenticationPrincipal Long adminId,
            HttpServletRequest request, HttpServletResponse response) {
        AdminUser admin = requireCurrentAdmin(adminId, request, response);
        CsrfToken csrf = csrfTokenRepository.loadDeferredToken(request, response).get();
        return sessionResponse(admin, csrf);
    }

    @PostMapping("/api/admin/auth/logout")
    @Operation(summary = "管理员退出登录", description = "销毁当前会话并清除浏览器 Cookie")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) {
        // 1. 有效会话退出需要 CSRF，框架负责销毁会话及清理 Cookie。
        if (request.getSession(false) != null) {
            if (authentication != null) {
                requireCsrf(request);
            }
            logoutHandler.logout(request, response, authentication);
        } else {
            // 已过期的会话没有可销毁的 Session，仍需按同一 Cookie 配置清除浏览器凭证。
            sessionIdResolver.expireSession(request, response);
        }
        return ResponseEntity.noContent().build();
    }

    /** 网关使用原业务请求的方法调用本接口，取得实时有效的管理员身份。 */
    @RequestMapping(path = "/internal/admin/auth/verify", method = {RequestMethod.GET, RequestMethod.POST,
            RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public AdminIdentityResponse validateInternal(@AuthenticationPrincipal Long adminId,
            HttpServletRequest request, HttpServletResponse response) {
        // 1. 写请求验证会话绑定的 CSRF Token。
        if (CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request)) {
            requireCsrf(request);
        }

        // 2. 查询管理员当前状态，返回网关转发所需的 ID 和角色。
        AdminUser admin = requireCurrentAdmin(adminId, request, response);
        return new AdminIdentityResponse(admin.getId().toString(), ADMIN_ROLES);
    }

    /** 查当前账号，账号删除或禁用时由框架销毁本次会话。 */
    private AdminUser requireCurrentAdmin(Long adminId, HttpServletRequest request, HttpServletResponse response) {
        try {
            return authService.currentAdmin(adminId);
        } catch (BusinessException exception) {
            logoutHandler.logout(request, response, SecurityContextHolder.getContext().getAuthentication());
            throw exception;
        }
    }

    /** 阶段 2 读取框架仓库中的 CSRF Token，阶段 3 由 CsrfFilter 接管校验。 */
    private void requireCsrf(HttpServletRequest request) {
        CsrfToken token = csrfTokenRepository.loadToken(request);
        String submitted = token == null ? null : request.getHeader(token.getHeaderName());
        if (submitted == null || !MessageDigest.isEqual(token.getToken().getBytes(StandardCharsets.UTF_8),
                submitted.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(ErrorCode.CSRF_INVALID);
        }
    }

    /** 复用当前账号查询结果构建前端会话摘要。 */
    private ResponseEntity<AdminSessionResponse> sessionResponse(AdminUser admin, CsrfToken csrf) {
        String nickname = admin.getNickname() != null ? admin.getNickname() : admin.getUsername();
        AdminSummary summary = new AdminSummary(admin.getId().toString(), admin.getUsername(), nickname, ADMIN_ROLES);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AdminSessionResponse(csrf.getToken(), summary));
    }

    public record AdminIdentityResponse(String adminId, List<String> roles) {}
    public record AdminSummary(String adminId, String username, String nickname, List<String> roles) {}
    public record AdminSessionResponse(String csrfToken, AdminSummary admin) {}
}
