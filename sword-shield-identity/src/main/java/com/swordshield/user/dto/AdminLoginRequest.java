package com.swordshield.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/** 管理员登录请求。 */
@Data
public class AdminLoginRequest {
    @NotBlank(message = "用户名不能为空")
    @Pattern(regexp = "[A-Za-z0-9_]{1,50}", message = "用户名须为 1 至 50 位字母、数字或下划线")
    private String username;

    @NotBlank(message = "密码不能为空")
    @BcryptPasswordLength
    private String password;
}
