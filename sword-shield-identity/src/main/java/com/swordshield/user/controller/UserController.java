package com.swordshield.user.controller;

import com.swordshield.common.ErrorCode;
import com.swordshield.user.dto.LoginRequest;
import org.springframework.http.ProblemDetail;
import com.swordshield.user.dto.LoginResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import com.swordshield.user.dto.RegisterRequest;
import com.swordshield.user.dto.UpdateUserProfileRequest;
import com.swordshield.user.dto.UserProfileDto;
import com.swordshield.user.service.UserService;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/user")
@Tag(name = "用户", description = "用户注册、登录及资料管理")
public class UserController {
    private final UserService service;

    public UserController(UserService service) {
        this.service = service;
    }

    @PostMapping("/auth/register")
    @Operation(summary = "用户注册", description = "注册后直接返回访问凭证与用户摘要")
    public ResponseEntity<LoginResponse> register(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "注册信息，包含 username / password / confirmPassword",
                    required = true,
                    content = @Content(schema = @Schema(example = "{\"username\":\"demo\",\"password\":\"123456\",\"confirmPassword\":\"123456\"}")))
            @Valid @RequestBody RegisterRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.register(body.getUsername(), body.getPassword(), body.getConfirmPassword()));
    }

    @PostMapping("/auth/login")
    @Operation(summary = "用户登录", description = "返回 accessToken 和导航栏用户摘要")
    public ResponseEntity<LoginResponse> login(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "登录信息，包含 username / password",
                    required = true,
                    content = @Content(schema = @Schema(example = "{\"username\":\"demo\",\"password\":\"123456\"}")))
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request) {
        String clientIp = resolveClientIp(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.login(body.getUsername(), body.getPassword(), clientIp));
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

    /** 身份存储故障不应被识别为凭证错误。 */
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ProblemDetail authUnavailable() {
        return ErrorCode.AUTH_SERVICE_UNAVAILABLE.problem();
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
