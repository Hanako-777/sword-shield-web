package com.swordshield.user.controller;

import com.swordshield.common.ErrorCode;
import com.swordshield.user.dto.AdminLoginRequest;
import com.swordshield.user.service.AdminAuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import org.springframework.http.ProblemDetail;
import java.util.List;

@RestController
@Tag(name = "管理员认证", description = "后台登录、会话校验与登出（Redis Session + CSRF）")
public class AdminAuthController {
    private final AdminAuthService authService;
    private final boolean cookieSecure;

    public AdminAuthController(
            AdminAuthService authService,
            @Value("${app.security.cookie.secure:false}") boolean cookieSecure) {
        this.authService = authService;
        this.cookieSecure = cookieSecure;
    }

    @PostMapping("/api/admin/auth/login")
    @Operation(summary = "管理员登录", description = "校验用户名密码后创建 Redis Session，通过 HttpOnly Cookie 下发 admin_session")
    public ResponseEntity<AdminSessionResponse> login(
            @Valid @RequestBody AdminLoginRequest body,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) String origin,
            HttpServletRequest request) {
        AdminAuthService.AdminLoginResult result = authService.login(
                body.getUsername(), body.getPassword(), resolveClientIp(request), origin);

        ResponseCookie cookie = ResponseCookie.from(AdminAuthService.ADMIN_SESSION_COOKIE, result.sessionId())
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api")
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(sessionResponse(result.profile()));
    }

    @GetMapping("/api/admin/auth/me")
    @Operation(summary = "获取当前管理员信息", description = "基于 admin_session Cookie 恢复页面刷新后的管理员信息与 CSRF Token")
    public ResponseEntity<AdminSessionResponse> me(
            @CookieValue(name = AdminAuthService.ADMIN_SESSION_COOKIE, required = false) String sessionId) {
        AdminAuthService.AdminProfile profile = authService.validateSession(sessionId, "GET", null, null, false);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(sessionResponse(profile));
    }

    @PostMapping("/api/admin/auth/logout")
    @Operation(summary = "管理员退出登录", description = "删除 Redis 会话并清除浏览器 admin_session Cookie")
    public ResponseEntity<Void> logout(
            @CookieValue(name = AdminAuthService.ADMIN_SESSION_COOKIE, required = false) String sessionId,
            @RequestHeader(name = "X-CSRF-Token", required = false) String csrfToken,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) String origin) {
        authService.logout(sessionId, csrfToken, origin);

        ResponseCookie clearCookie = ResponseCookie.from(AdminAuthService.ADMIN_SESSION_COOKIE, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Lax")
                .path("/api")
                .maxAge(0)
                .build();

        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                .build();
    }

    /**
     * 仅供 Gateway ForwardAuth 内部调用，不得通过网关暴露给外部客户端。
     */
    @RequestMapping(path = "/internal/admin/auth/verify", method = {RequestMethod.GET, RequestMethod.POST,
            RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public AdminIdentityResponse validateInternal(
            @CookieValue(name = AdminAuthService.ADMIN_SESSION_COOKIE, required = false) String sessionId,
            HttpServletRequest request,
            @RequestHeader(name = "X-CSRF-Token", required = false) String csrfToken,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) String origin) {
        AdminAuthService.AdminProfile profile = authService.validateSession(sessionId, request.getMethod(), csrfToken, origin, true);
        return new AdminIdentityResponse(profile.adminId(), profile.roles());
    }

    public record AdminIdentityResponse(String adminId, List<String> roles) {}
    public record AdminSummary(String adminId, String username, String nickname, List<String> roles) {}
    public record AdminSessionResponse(String csrfToken, AdminSummary admin) {}

    /** 浏览器需要展示资料与 CSRF 令牌，内部认证只返回 ID 和角色。 */
    private AdminSessionResponse sessionResponse(AdminAuthService.AdminProfile profile) {
        return new AdminSessionResponse(profile.csrfToken(), new AdminSummary(
                profile.adminId(), profile.username(), profile.nickname(), profile.roles()));
    }

    /** 认证存储不可用时保留浏览器登录状态。 */
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ProblemDetail authUnavailable() {
        return ErrorCode.AUTH_SERVICE_UNAVAILABLE.problem();
    }

    @ExceptionHandler(SecurityException.class)
    public ProblemDetail missingSession() {
        return ErrorCode.ADMIN_SESSION_INVALID.problem();
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (request == null) return null;
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) return realIp.trim();
        return request.getRemoteAddr();
    }
}
