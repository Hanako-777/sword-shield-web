package com.swordshield.user.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 用户注册请求 DTO。
 *
 * <p>用于注册新用户，包含两次密码输入以做一致性校验。
 */
@Data
public class RegisterRequest {
    /** 用户名（用于登录）。 */
    @NotBlank(message = "用户名不能为空")
    private String username;

    /** 密码（明文）。 */
    @NotBlank(message = "密码不能为空")
    private String password;

    /** 确认密码（需与 {@code password} 一致）。 */
    @NotBlank(message = "确认密码不能为空")
    private String confirmPassword;
}
