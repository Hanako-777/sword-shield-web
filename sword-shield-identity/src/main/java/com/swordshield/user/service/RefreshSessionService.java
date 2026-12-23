package com.swordshield.user.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** 管理普通用户的 Redis 刷新会话。 */
@Service
public class RefreshSessionService {
    private static final Duration IDLE_LIFETIME = Duration.ofDays(7);
    private static final Duration ABSOLUTE_LIFETIME = Duration.ofDays(30);
    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}");
    private static final DefaultRedisScript<Long> CREATE = script("redis/refresh-session-create.lua");
    private static final DefaultRedisScript<Long> REVOKE = script("redis/refresh-session-revoke.lua");

    private final StringRedisTemplate redis;
    private final SecureRandom random = new SecureRandom();

    public RefreshSessionService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 为已认证用户创建独立会话，返回 RT 及 Cookie 剩余有效期。 */
    public IssuedRefreshToken create(Long userId) {
        // 1. 独立生成会话 ID 和随机秘密，只计算完整凭证的摘要用于存储。
        String sid = randomPart(16);
        String token = sid + "." + randomPart(32);

        // 2. Redis 原子保存会话和过期时间，返回 Cookie 使用的剩余时间。
        long remainingMillis = redis.execute(CREATE, List.of(sessionKey(sid)),
                userId.toString(), hash(token), Long.toString(IDLE_LIFETIME.toMillis()),
                Long.toString(ABSOLUTE_LIFETIME.toMillis()));
        return new IssuedRefreshToken(token, Duration.ofMillis(remainingMillis));
    }

    /** 撤销提交凭证所属的会话，缺失或未知凭证无需修改 Redis。 */
    public void revoke(String token) {
        // 1. 检查凭证格式，避免未经验证的输入进入 Redis Key。
        if (token == null || !TOKEN_FORMAT.matcher(token).matches()) {
            return;
        }
        String sid = token.substring(0, token.indexOf('.'));
        String digest = hash(token);

        // 2. 在 Redis 内确认凭证归属后删除会话，避免与后续轮换交错。
        redis.execute(REVOKE, List.of(sessionKey(sid), "auth:rt:{" + sid + "}:" + digest), digest);
    }

    private String randomPart(int bytes) {
        byte[] secret = new byte[bytes];
        random.nextBytes(secret);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String sessionKey(String sid) {
        return "auth:session:{" + sid + "}";
    }

    private static DefaultRedisScript<Long> script(String resource) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(resource));
        script.setResultType(Long.class);
        return script;
    }

    /** 仅供认证服务内部设置 Cookie，响应正文使用 LoginResponse。 */
    public record IssuedRefreshToken(String token, Duration remainingLifetime) {}
}
