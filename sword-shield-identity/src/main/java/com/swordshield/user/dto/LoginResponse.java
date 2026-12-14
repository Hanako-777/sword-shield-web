package com.swordshield.user.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 登录和注册共用的访问凭证与导航栏摘要。 */
public record LoginResponse(String accessToken, UserSummary user) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record UserSummary(String userId, String username, String nickname, String avatarUrl) {}
}
