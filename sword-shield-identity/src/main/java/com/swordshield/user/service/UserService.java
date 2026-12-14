package com.swordshield.user.service;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;

import com.swordshield.common.JwtUtil;
import com.swordshield.user.domain.User;
import com.swordshield.user.dto.LoginResponse;
import com.swordshield.user.dto.UpdateUserProfileRequest;
import com.swordshield.user.dto.UserProfileDto;
import com.swordshield.user.repository.UserRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * 用户账户应用服务。
 *
 * <p>负责注册、登录（签发 JWT）、以及用户资料查询/更新等用例。
 * 领域对象为 {@link com.swordshield.user.domain.User}，接口层 DTO 位于 {@code com.swordshield.user.dto}。
 */
@Service
public class UserService {
    private final UserRepository repo;
    private final LoginSecurityService loginSecurityService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public UserService(UserRepository repo, LoginSecurityService loginSecurityService) {
        this.repo = repo;
        this.loginSecurityService = loginSecurityService;
    }

    /** 由入口校验用户名与密码，保存账号后直接返回登录摘要。 */
    public LoginResponse register(String username, String password, String confirmPassword) {
        if (!password.equals(confirmPassword)) {
            throw new IllegalArgumentException("两次输入的密码不一致");
        }
        repo.findByUsername(username).ifPresent(u -> {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        });
        User u = new User();
        u.setUsername(username);
        u.setPasswordHash(encoder.encode(password));
        u.setAvatarUrl("/static/default-avatar.png");
        u.setStatus(1);  // 1 = 正常状态
        u.setCreatedAt(Instant.now());
        u.setUpdatedAt(Instant.now());
        return issueAccessToken(repo.save(u));
    }

    /** 复用已加载的用户，避免前端登录后再查一次资料。 */
    private LoginResponse issueAccessToken(User user) {
        String userId = user.getId().toString();
        return new LoginResponse(JwtUtil.generateToken(userId), new LoginResponse.UserSummary(
                userId, user.getUsername(), user.getNickname(), user.getAvatarUrl()));
    }

    /** 校验登录凭证，成功签发 AT，凭证错误计入登录失败次数。 */
    public LoginResponse login(String username, String password, String clientIp) {
        loginSecurityService.beforeLogin(username, clientIp);

        try {
            User u = repo.findByUsername(username).orElseThrow(() ->
                    new BusinessException(ErrorCode.INVALID_CREDENTIALS));
            if (!encoder.matches(password, u.getPasswordHash())) {
                throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
            }

            LoginResponse session = issueAccessToken(u);
            loginSecurityService.onLoginSuccess(username);
            return session;
        } catch (BusinessException e) {
            loginSecurityService.onLoginFailure(username, clientIp);
            throw e;
        }
    }

    public UserProfileDto getProfile(Long id) {
        User u = repo.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return toProfileDto(u);
    }

    public UserProfileDto updateProfile(Long id, UpdateUserProfileRequest req) {
        User u = repo.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        u.setNickname(req.getNickname());
        u.setGender(req.getGender());
        u.setPhone(req.getPhone());
        u.setEmail(req.getEmail());
        u.setAvatarUrl(req.getAvatarUrl());
        u.setUpdatedAt(Instant.now());
        return toProfileDto(repo.save(u));
    }

    private UserProfileDto toProfileDto(User u) {
        UserProfileDto dto = new UserProfileDto();
        dto.setUserId(u.getId().toString());
        dto.setUsername(u.getUsername());
        dto.setNickname(u.getNickname());
        dto.setGender(u.getGender());
        dto.setPhone(u.getPhone());
        dto.setEmail(u.getEmail());
        dto.setAvatarUrl(u.getAvatarUrl());
        dto.setStatus(u.getStatus());
        dto.setCreatedAt(u.getCreatedAt());
        dto.setUpdatedAt(u.getUpdatedAt());
        return dto;
    }
}
