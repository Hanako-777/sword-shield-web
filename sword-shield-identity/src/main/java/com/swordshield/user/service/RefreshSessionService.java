package com.swordshield.user.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;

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
    private static final DefaultRedisScript<List> ROTATE = new DefaultRedisScript<>();

    static {
        ROTATE.setLocation(new ClassPathResource("redis/refresh-session-rotate.lua"));
        ROTATE.setResultType(List.class);
    }

    private final StringRedisTemplate redis;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec hmacKey;

    public RefreshSessionService(StringRedisTemplate redis,
                                 @Value("${app.security.refresh.hmac-key}") String encodedKey) {
        this.redis = redis;
        byte[] key = Base64.getDecoder().decode(encodedKey);
        if (key.length != 32) {
            throw new IllegalArgumentException("REFRESH_HMAC_KEY 必须为 Base64 编码的 32 字节密钥");
        }
        this.hmacKey = new SecretKeySpec(key, "HmacSHA256");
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
        redis.execute(REVOKE, List.of(sessionKey(sid), historyKey(sid, digest)), digest);
    }

    /** 解析凭证和读取会话所属用户，供账号查询使用；最终凭证归属由 Lua 判断。 */
    public RefreshAttempt prepareRefresh(String token) {
        if (token == null || !TOKEN_FORMAT.matcher(token).matches()) {
            return null;
        }
        String sid = token.substring(0, token.indexOf('.'));
        String submittedHash = hash(token);
        Object userId = redis.opsForHash().get(sessionKey(sid), "userId");
        String nextToken = deriveNextToken(sid, token);
        return new RefreshAttempt(sid, submittedHash, nextToken, hash(nextToken),
                userId == null ? null : Long.valueOf(userId.toString()));
    }

    /** 由 Redis 原子决定是否轮换、恢复、仅签发 AT 或撤销会话。 */
    public RefreshOutcome rotate(RefreshAttempt attempt, boolean accountEnabled) {
        // 1. 脚本以 Redis 当前状态为准，Java 只传摘要、账号检查结果和空闲期限。
        List<?> result = redis.execute(ROTATE,
                List.of(sessionKey(attempt.sid()), historyKey(attempt.sid(), attempt.submittedHash())),
                attempt.submittedHash(), attempt.nextHash(), accountEnabled ? "1" : "0",
                Long.toString(IDLE_LIFETIME.toMillis()));
        RefreshStatus status = RefreshStatus.valueOf(result.get(0).toString());

        // 2. 只有轮换或恢复同一后继时，才将候选凭证交给 Controller 写 Cookie。
        IssuedRefreshToken issued = null;
        if (status == RefreshStatus.ROTATED || status == RefreshStatus.RECOVERED) {
            issued = new IssuedRefreshToken(attempt.nextToken(),
                    Duration.ofMillis(Long.parseLong(result.get(1).toString())));
        }
        return new RefreshOutcome(status, issued);
    }

    /** 对完整旧 RT 进行确定性 HMAC 派生，以便弱网重试重新获得同一后继。 */
    private String deriveNextToken(String sid, String token) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(hmacKey);
            return sid + "." + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(token.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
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

    private static String historyKey(String sid, String digest) {
        return "auth:rt:{" + sid + "}:" + digest;
    }

    private static DefaultRedisScript<Long> script(String resource) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(resource));
        script.setResultType(Long.class);
        return script;
    }

    /** 仅供认证服务内部设置 Cookie，响应正文使用 LoginResponse。 */
    public record IssuedRefreshToken(String token, Duration remainingLifetime) {}

    public record RefreshAttempt(String sid, String submittedHash, String nextToken, String nextHash, Long userId) {}

    public enum RefreshStatus { AT_ONLY, ROTATED, RECOVERED, INVALID, SESSION_GONE, REPLAY, ACCOUNT_UNAVAILABLE }

    public record RefreshOutcome(RefreshStatus status, IssuedRefreshToken refreshToken) {}
}
