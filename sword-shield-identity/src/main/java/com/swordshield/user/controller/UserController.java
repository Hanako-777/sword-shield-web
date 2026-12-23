package com.swordshield.user.controller;

import com.swordshield.common.BusinessException;
import com.swordshield.user.dto.LoginRequest;
import com.swordshield.user.dto.LoginResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import com.swordshield.user.dto.RegisterRequest;
import com.swordshield.user.dto.UpdateUserProfileRequest;
import com.swordshield.user.dto.UserProfileDto;
import com.swordshield.user.service.UserService;
import com.swordshield.user.service.RefreshSessionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Locale;
import java.time.Duration;

@RestController
@RequestMapping("/api/user")
@Tag(name = "用户", description = "用户注册、登录及资料管理")
public class UserController {
    private static final String REFRESH_COOKIE = "refresh_token";
    private final UserService service;
    private final RefreshSessionService refreshSessions;
    private final boolean cookieSecure;

    public UserController(UserService service, RefreshSessionService refreshSessions,
                          @Value("${app.security.refresh.cookie-secure}") boolean cookieSecure) {
        this.service = service;
        this.refreshSessions = refreshSessions;
        this.cookieSecure = cookieSecure;
    }

    @PostMapping("/auth/register")
    @Operation(summary = "用户注册", description = "注册后创建刷新会话、下发 Cookie 并返回访问凭证与用户摘要")
    public ResponseEntity<LoginResponse> register(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "注册信息，包含 username / password",
                    required = true,
                    content = @Content(schema = @Schema(example = "{\"username\":\"demo\",\"password\":\"123456\"}")))
            @Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        return loginResponse(HttpStatus.CREATED,
                service.register(body.getUsername().toLowerCase(Locale.ROOT), body.getPassword(), request.getRemoteAddr()));
    }

    @PostMapping("/auth/login")
    @Operation(summary = "用户登录", description = "创建刷新会话、下发 Cookie 并返回 accessToken 和用户摘要")
    public ResponseEntity<LoginResponse> login(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "登录信息，包含 username / password",
                    required = true,
                    content = @Content(schema = @Schema(example = "{\"username\":\"demo\",\"password\":\"123456\"}")))
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request) {
        return loginResponse(HttpStatus.OK,
                service.login(body.getUsername().toLowerCase(Locale.ROOT), body.getPassword(), request.getRemoteAddr()));
    }

    /** 撤销当前刷新会话并清 Cookie；重复退出仍返回 204。 */
    @PostMapping("/auth/logout")
    @Operation(summary = "用户退出", description = "撤销当前刷新会话并清除刷新凭证 Cookie")
    public ResponseEntity<Void> logout(@CookieValue(name = REFRESH_COOKIE, required = false) String token) {
        // Redis 故障时异常向外传播，只有确认退出结果后才清理 Cookie。
        refreshSessions.revoke(token);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString()).build();
    }

    /** 刷新时仅在轮换或恢复成功时下发 RT，失效会话按结果清 Cookie。 */
    @PostMapping("/auth/refresh")
    @Operation(summary = "刷新用户凭证", description = "使用 RT 换取访问令牌，并按轮换结果设置 Cookie")
    public ResponseEntity<LoginResponse> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String token,
                                                  HttpServletResponse response) {
        var result = service.refresh(token);
        if (result.error() != null) {
            if (result.clearCookie()) {
                response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString());
            }
            throw new BusinessException(result.error());
        }
        return loginResponse(HttpStatus.OK, result.login());
    }

    /** 登录、注册和刷新共用 Cookie 下发及禁止缓存的响应规则。 */
    private ResponseEntity<LoginResponse> loginResponse(HttpStatus status, UserService.LoginResult login) {
        var refresh = login.refreshToken();
        var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (refresh != null) {
            response.header(HttpHeaders.SET_COOKIE, refreshCookie(refresh.token(), refresh.remainingLifetime()).toString());
        }
        return response.body(login.response());
    }

    /** 下发与清除 RT 使用相同的 Cookie 名称、路径和安全属性。 */
    private ResponseCookie refreshCookie(String token, Duration lifetime) {
        return ResponseCookie.from(REFRESH_COOKIE, token).httpOnly(true).secure(cookieSecure)
                .sameSite("Lax").path("/api/user/auth").maxAge(lifetime).build();
    }

    @GetMapping("/profile")
    @Operation(summary = "查询用户资料", description = "根据网关确认的当前身份获取基本信息")
    public UserProfileDto profile(@RequestHeader("X-User-Id") Long id) {
        return service.getProfile(id);
    }

    @PutMapping("/profile")
    @Operation(summary = "更新用户资料", description = "修改昵称、性别、联系方式和头像")
    public UserProfileDto update(@RequestHeader("X-User-Id") Long id,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "用户资料", required = true) @RequestBody UpdateUserProfileRequest body) {
        return service.updateProfile(id, body);
    }
}
