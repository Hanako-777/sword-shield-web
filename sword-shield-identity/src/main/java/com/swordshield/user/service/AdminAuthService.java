package com.swordshield.user.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swordshield.common.ForbiddenException;
import com.swordshield.user.domain.AdminUser;
import com.swordshield.user.repository.AdminUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;

/**
 * 后台管理员鉴权与 Redis Session 管理服务。
 *
 * <p>核心防护：
 * <ul>
 *   <li>管理员会话存储在 Redis（8 小时滑动过期），禁用或退出时删除 Redis Key 立即生效；</li>
 *   <li>服务端绑定随机 CSRF Token（Synchronizer Token 模式），状态变更请求强制比对；</li>
 *   <li>写请求与登录/登出校验 Origin 白名单，阻断跨站伪造。</li>
 * </ul>
 */
@Service
public class AdminAuthService {
    private static final Logger log = LoggerFactory.getLogger(AdminAuthService.class);

    public static final String ADMIN_SESSION_COOKIE = "admin_session";
    private static final String SESSION_KEY_PREFIX = "ss:admin:session:";
    private static final String USER_SESSIONS_KEY_PREFIX = "ss:admin:sessions:";
    private static final Duration SESSION_TTL = Duration.ofHours(8);
    private static final Duration USER_SESSIONS_INDEX_TTL = Duration.ofHours(24);
    private static final Set<String> SAFE_HTTP_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final AdminUserRepository adminUserRepo;
    private final LoginSecurityService loginSecurityService;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Set<String> allowedOrigins;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final SecureRandom secureRandom = new SecureRandom();

    public AdminAuthService(
            AdminUserRepository adminUserRepo,
            LoginSecurityService loginSecurityService,
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            @Value("${app.security.allowed-origins:http://localhost:5173,http://127.0.0.1:5173,http://localhost:8080,http://127.0.0.1:8080}")
            String allowedOriginsConfig) {
        this.adminUserRepo = adminUserRepo;
        this.loginSecurityService = loginSecurityService;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.allowedOrigins = parseAllowedOrigins(allowedOriginsConfig);
    }

    public AdminLoginResult login(String username, String password, String clientIp, String origin) {
        verifyOrigin(origin);
        String rateKey = "admin:" + (username == null ? "" : username.trim());
        loginSecurityService.beforeLogin(rateKey, clientIp);

        try {
            AdminUser admin = adminUserRepo.findByUsername(username)
                    .orElseThrow(() -> new IllegalArgumentException("管理员用户名或密码错误"));

            if (!encoder.matches(password, admin.getPasswordHash())) {
                throw new IllegalArgumentException("管理员用户名或密码错误");
            }

            if (admin.getStatus() == null || admin.getStatus() != 1) {
                throw new ForbiddenException("管理员账号已被禁用");
            }

            String sessionId = randomHex(32);
            String csrfToken = randomHex(32);
            saveSession(sessionId, admin.getId(), csrfToken);
            loginSecurityService.onLoginSuccess(rateKey);

            return new AdminLoginResult(sessionId, csrfToken, toProfile(admin, csrfToken));
        } catch (IllegalArgumentException e) {
            loginSecurityService.onLoginFailure(rateKey, clientIp);
            throw e;
        }
    }

    /**
     * 校验管理员会话并滑动续期。
     *
     * @param sessionId   Cookie 中的 admin_session
     * @param httpMethod  原始 HTTP 请求方法
     * @param csrfHeader  请求头中的 X-CSRF-Token
     * @param origin      请求头中的 Origin
     * @param enforceCsrf 是否对写操作强制校验 Origin 与 CSRF Token
     */
    public Map<String, Object> validateSession(String sessionId,
                                               String httpMethod,
                                               String csrfHeader,
                                               String origin,
                                               boolean enforceCsrf) {
        boolean writeRequest = isWriteMethod(httpMethod);
        if (enforceCsrf && writeRequest) {
            verifyOrigin(origin);
        }

        if (!StringUtils.hasText(sessionId)) {
            throw new SecurityException("未登录，请先登录");
        }

        SessionRecord record = readSession(sessionId);
        if (record == null) {
            throw new SecurityException("登录会话已过期，请重新登录");
        }

        if (enforceCsrf && writeRequest) {
            if (!constantTimeEquals(record.csrfToken(), csrfHeader)) {
                throw new ForbiddenException("CSRF 校验失败");
            }
        }

        AdminUser admin = adminUserRepo.findById(record.adminId())
                .orElseThrow(() -> {
                    deleteSingleSession(sessionId, record.adminId());
                    return new SecurityException("管理员账号不存在");
                });

        if (admin.getStatus() == null || admin.getStatus() != 1) {
            revokeAllSessions(admin.getId());
            throw new DisabledAdminSessionException();
        }

        // 同步续期反向索引，避免批量撤销时找不到仍然有效的会话。
        redis.expire(sessionKey(sessionId), SESSION_TTL);
        redis.expire(userSessionsKey(admin.getId()), USER_SESSIONS_INDEX_TTL);
        return toProfile(admin, record.csrfToken());
    }

    /**
     * 管理员退出登录。
     * 若当前会话有效则强制校验 Origin 与 CSRF Token（防跨站强制登出）；
     * 若会话本来就不存在或已过期则幂等成功。
     */
    public void logout(String sessionId, String csrfHeader, String origin) {
        verifyOrigin(origin);
        if (!StringUtils.hasText(sessionId)) {
            return;
        }
        SessionRecord record = readSession(sessionId);
        if (record == null) {
            return;
        }
        if (!constantTimeEquals(record.csrfToken(), csrfHeader)) {
            throw new ForbiddenException("CSRF 校验失败");
        }
        deleteSingleSession(sessionId, record.adminId());
    }

    /**
     * 封禁或强制踢下线时调用：按反向索引一键删除该管理员名下所有 Redis 会话。
     */
    public void revokeAllSessions(Long adminId) {
        if (adminId == null) {
            return;
        }
        String indexKey = userSessionsKey(adminId);
        Set<String> sessionIds = redis.opsForSet().members(indexKey);
        if (sessionIds != null && !sessionIds.isEmpty()) {
            List<String> keysToDelete = new ArrayList<>(sessionIds.size() + 1);
            for (String sid : sessionIds) {
                keysToDelete.add(sessionKey(sid));
            }
            keysToDelete.add(indexKey);
            redis.delete(keysToDelete);
        } else {
            redis.delete(indexKey);
        }
    }

    public void verifyOrigin(String origin) {
        if (!StringUtils.hasText(origin)) {
            return;
        }
        String normalized = normalizeOrigin(origin);
        if (!allowedOrigins.contains(normalized)) {
            log.warn("Blocked admin request from untrusted origin: {}", origin);
            throw new ForbiddenException("非法的请求来源");
        }
    }

    private void saveSession(String sessionId, Long adminId, String csrfToken) {
        try {
            String json = objectMapper.writeValueAsString(new SessionRecord(adminId, csrfToken));
            redis.opsForValue().set(sessionKey(sessionId), json, SESSION_TTL);
            String indexKey = userSessionsKey(adminId);
            redis.opsForSet().add(indexKey, sessionId);
            redis.expire(indexKey, USER_SESSIONS_INDEX_TTL);
        } catch (Exception e) {
            throw new IllegalStateException("写入管理员会话失败", e);
        }
    }

    private SessionRecord readSession(String sessionId) {
        String raw = redis.opsForValue().get(sessionKey(sessionId));
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            SessionRecord record = objectMapper.readValue(raw, SessionRecord.class);
            if (record == null || record.adminId() == null || !StringUtils.hasText(record.csrfToken())) {
                return null;
            }
            return record;
        } catch (Exception e) {
            log.warn("Invalid admin session payload in Redis for key={}", sessionKey(sessionId));
            return null;
        }
    }

    private void deleteSingleSession(String sessionId, Long adminId) {
        redis.delete(sessionKey(sessionId));
        if (adminId != null) {
            redis.opsForSet().remove(userSessionsKey(adminId), sessionId);
        }
    }

    private Map<String, Object> toProfile(AdminUser admin, String csrfToken) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("adminId", String.valueOf(admin.getId()));
        map.put("username", admin.getUsername());
        map.put("nickname", admin.getNickname() != null ? admin.getNickname() : admin.getUsername());
        map.put("roles", List.of("ADMIN"));
        map.put("csrfToken", csrfToken);
        return map;
    }

    private boolean isWriteMethod(String method) {
        if (!StringUtils.hasText(method)) {
            return false;
        }
        return !SAFE_HTTP_METHODS.contains(method.trim().toUpperCase(Locale.ROOT));
    }

    private boolean constantTimeEquals(String expected, String actual) {
        if (!StringUtils.hasText(expected) || !StringUtils.hasText(actual)) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8)
        );
    }

    private String randomHex(int numBytes) {
        byte[] bytes = new byte[numBytes];
        secureRandom.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static String sessionKey(String sessionId) {
        return SESSION_KEY_PREFIX + sessionId;
    }

    private static String userSessionsKey(Long adminId) {
        return USER_SESSIONS_KEY_PREFIX + adminId;
    }

    private static Set<String> parseAllowedOrigins(String config) {
        Set<String> result = new HashSet<>();
        if (StringUtils.hasText(config)) {
            for (String item : config.split(",")) {
                String normalized = normalizeOrigin(item);
                if (!normalized.isEmpty()) {
                    result.add(normalized);
                }
            }
        }
        return result;
    }

    private static String normalizeOrigin(String origin) {
        String s = origin == null ? "" : origin.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.toLowerCase(Locale.ROOT);
    }

    /** 已登录的管理员被禁用，客户端需要退出后台。 */
    public static final class DisabledAdminSessionException extends ForbiddenException {
        private DisabledAdminSessionException() {
            super("管理员账号已被禁用");
        }
    }

    public record SessionRecord(Long adminId, String csrfToken) {}

    public record AdminLoginResult(String sessionId, String csrfToken, Map<String, Object> profile) {}
}
