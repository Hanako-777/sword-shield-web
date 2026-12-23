package com.swordshield.user.service;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;

import com.swordshield.user.domain.User;
import com.swordshield.user.dto.LoginResponse;
import com.swordshield.user.dto.UpdateUserProfileRequest;
import com.swordshield.user.dto.UserProfileDto;
import com.swordshield.user.repository.UserRepository;
import com.swordshield.user.service.LoginSecurityService.AccountType;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Locale;

/**
 * 用户账户应用服务。
 *
 * <p>负责注册、登录（签发 JWT）、以及用户资料查询/更新等用例。
 * 领域对象为 {@link com.swordshield.user.domain.User}，接口层 DTO 位于 {@code com.swordshield.user.dto}。
 */
@Service
public class UserService {
    private static final Logger log = LoggerFactory.getLogger(UserService.class);
    private final UserRepository repo;
    private final LoginSecurityService loginSecurityService;
    private final AccessTokenService accessTokenService;
    private final RefreshSessionService refreshSessionService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public UserService(UserRepository repo, LoginSecurityService loginSecurityService, AccessTokenService accessTokenService,
                       RefreshSessionService refreshSessionService) {
        this.repo = repo;
        this.loginSecurityService = loginSecurityService;
        this.accessTokenService = accessTokenService;
        this.refreshSessionService = refreshSessionService;
    }

    /** 用户名唯一索引名称，与数据库表 user 的 uk_username 保持一致。 */
    private static final String USERNAME_UNIQUE_CONSTRAINT = "uk_username";

    /**
     * 注册新用户并建立登录会话。
     *
     * @param username        用户名（入口已校验非空白）
     * @param password        明文密码（入口已校验非空白）
     * @param clientIp 经过可信代理转发的客户端 IP
     * @return 新建用户的登录响应及刷新凭证
     */
    public LoginResult register(String username, String password, String clientIp) {
        // 1. 注册和用户登录共享 IP 限额，再检查用户名是否已存在。
        loginSecurityService.checkIpRate(AccountType.PORTAL, clientIp);
        repo.findByUsername(username).ifPresent(u -> {
            throw new BusinessException(ErrorCode.CONFLICT, "用户名已存在");
        });

        // 2. 构造正常状态的用户记录并对密码进行 BCrypt 哈希。
        User u = new User();
        u.setUsername(username);
        u.setPasswordHash(encoder.encode(password));
        u.setAvatarUrl("/static/default-avatar.png");
        u.setStatus(1);  // 1 = 正常状态
        u.setCreatedAt(Instant.now());
        u.setUpdatedAt(Instant.now());

        // 3. 保存用户；并发注册触发用户名唯一约束时转换为 409 CONFLICT。
        // 本方法未标注事务，且 User 主键采用 IDENTITY 自增策略，repo.save 会立即执行 INSERT 并提交事务，
        // 无需额外 saveAndFlush 即可在此处捕获唯一索引冲突。
        User saved;
        try {
            saved = repo.save(u);
        } catch (DataIntegrityViolationException exception) {
            if (isUsernameUniqueViolation(exception)) {
                throw new BusinessException(ErrorCode.CONFLICT, "用户名已存在", exception);
            }
            throw exception;
        }

        // 4. 账号创建完成后建立刷新会话，Redis 故障由公共异常处理器处理。
        return createLogin(saved);
    }

    /**
     * 判断数据完整性异常是否由用户名唯一索引冲突引起。
     *
     * @param exception Spring 抛出的数据库完整性异常
     * @return 明确命中 uk_username 唯一约束时返回 true，否则返回 false
     */
    // 只转换能明确识别为用户名唯一约束的冲突，避免将字段超长、非空约束等其他完整性错误误报为用户名已存在。
    private static boolean isUsernameUniqueViolation(Throwable exception) {
        Throwable current = exception;
        int depth = 0;
        while (current != null && depth++ < 12) {
            if (current instanceof ConstraintViolationException violation) {
                String constraint = violation.getConstraintName();
                if (constraint != null) {
                    String normalized = constraint.replace("`", "").replace("\"", "").trim().toLowerCase(Locale.ROOT);
                    if (USERNAME_UNIQUE_CONSTRAINT.equals(normalized)
                            || normalized.endsWith("." + USERNAME_UNIQUE_CONSTRAINT)) {
                        return true;
                    }
                }
            }
            current = current.getCause();
        }
        return false;
    }

    /** 复用已加载的用户，避免前端登录后再查一次资料。 */
    private LoginResult createLogin(User user) {
        LoginResponse response = issueAccessToken(user);
        return new LoginResult(response, refreshSessionService.create(user.getId()));
    }

    /** 注册、登录、刷新复用已加载的用户生成 AT 和摘要。 */
    private LoginResponse issueAccessToken(User user) {
        String userId = user.getId().toString();
        return new LoginResponse(accessTokenService.issueAccessToken(user.getId()), new LoginResponse.UserSummary(
                userId, user.getUsername(), user.getNickname(), user.getAvatarUrl()));
    }

    /** 登录响应正文和仅供 Controller 设置 Cookie 的刷新凭证。 */
    public record LoginResult(LoginResponse response, RefreshSessionService.IssuedRefreshToken refreshToken) {}

    /** 刷新结果包含成功响应或业务错误，明确是否需要清除 RT Cookie。 */
    public record RefreshResult(LoginResult login, ErrorCode error, boolean clearCookie) {}

    /** 使用 RT 恢复当前用户，并由 Redis 原子完成轮换或撤销。 */
    public RefreshResult refresh(String refreshToken) {
        // 1. 解析 RT，读取所属用户；未知格式与已失效会话分别处理。
        var attempt = refreshSessionService.prepareRefresh(refreshToken);
        if (attempt == null) {
            return new RefreshResult(null, ErrorCode.REFRESH_TOKEN_INVALID, false);
        }
        if (attempt.userId() == null) {
            return new RefreshResult(null, ErrorCode.REFRESH_TOKEN_INVALID, true);
        }

        // 2. 查询账号实际状态。数据库异常交给公共异常处理器。
        User user = repo.findById(attempt.userId()).orElse(null);
        boolean enabled = user != null && Integer.valueOf(1).equals(user.getStatus());
        var outcome = refreshSessionService.rotate(attempt, enabled);

        // 3. 按 Lua 确认的结果签发 AT、下发返回的 RT 或拒绝请求。
        return switch (outcome.status()) {
            case AT_ONLY, ROTATED, RECOVERED -> new RefreshResult(
                    new LoginResult(issueAccessToken(user), outcome.refreshToken()), null, false);
            case INVALID -> new RefreshResult(null, ErrorCode.REFRESH_TOKEN_INVALID, false);
            case SESSION_GONE -> new RefreshResult(null, ErrorCode.REFRESH_TOKEN_INVALID, true);
            case ACCOUNT_UNAVAILABLE -> new RefreshResult(null,
                    user == null ? ErrorCode.REFRESH_TOKEN_INVALID : ErrorCode.ACCOUNT_DISABLED, true);
            case REPLAY -> {
                log.warn("检测到 RT 重放，已撤销刷新会话 userId={}", attempt.userId());
                yield new RefreshResult(null, ErrorCode.REFRESH_TOKEN_INVALID, true);
            }
        };
    }

    /** 校验登录凭证，成功建立登录会话，凭证错误计入登录失败次数。 */
    public LoginResult login(String username, String password, String clientIp) {
        // 1. 限制请求频率，并检查账号是否已锁定。
        loginSecurityService.beforeLogin(AccountType.PORTAL, username, clientIp);

        // 2. 仅当用户名或密码错误时累计失败次数。
        User user = repo.findByUsername(username).orElse(null);
        if (user == null || !encoder.matches(password, user.getPasswordHash())) {
            loginSecurityService.recordFailure(AccountType.PORTAL, username);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        // 3. 确认账号启用，清除失败记录后建立登录会话。
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }
        loginSecurityService.clearFailures(AccountType.PORTAL, username);
        return createLogin(user);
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
