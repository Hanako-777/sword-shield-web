package com.swordshield.user;

import com.swordshield.common.GlobalExceptionHandler;
import com.swordshield.user.controller.UserController;
import com.swordshield.user.domain.User;
import com.swordshield.user.repository.UserRepository;
import com.swordshield.user.service.LoginSecurityService;
import com.swordshield.user.service.RefreshSessionService;
import com.swordshield.user.service.RefreshSessionService.RefreshStatus;
import com.swordshield.user.service.UserService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 使用真实 Redis 和生产 Lua 验证刷新会话生命周期及 HTTP 结果。 */
@EnabledIfSystemProperty(named = "login.test.redis.port", matches = "[0-9]+")
class RefreshSessionRedisTest {
    static final String TEST_HMAC_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;
    private RefreshSessionService sessions;
    private final List<String> createdSids = new ArrayList<>();

    @BeforeEach
    void connect() {
        factory = new LettuceConnectionFactory("127.0.0.1", Integer.parseInt(System.getProperty("login.test.redis.port")));
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
        sessions = new RefreshSessionService(redis, TEST_HMAC_KEY);
    }

    @AfterEach
    void cleanup() {
        for (String sid : createdSids) {
            redis.delete("auth:session:{" + sid + "}");
            var history = redis.keys("auth:rt:{" + sid + "}:*");
            if (history != null && !history.isEmpty()) redis.delete(history);
        }
        factory.destroy();
    }

    @Test
    void concurrentRotationAndLostResponseRecoverSameSuccessor() throws Exception {
        String a = create();
        String key = key(a);
        assertEquals(4L, redis.opsForHash().size(key));
        assertEquals("42", redis.opsForHash().get(key, "userId"));
        assertEquals(Duration.ofDays(30).toMillis(), field(key, "absExpiresAt") - field(key, "currentCreatedAt"));
        assertTrue(redis.getExpire(key, TimeUnit.MILLISECONDS) <= Duration.ofDays(7).toMillis());
        assertEquals(RefreshStatus.AT_ONLY, rotate(a, true).status());

        // 1. 两个真实并发调用使用同一 A，只有一个执行轮换，另一请求恢复 B。
        setAge(a, 20000);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return rotate(a, true); });
            var second = pool.submit(() -> { start.await(); return rotate(a, true); });
            start.countDown();
            var one = first.get(10, TimeUnit.SECONDS);
            var two = second.get(10, TimeUnit.SECONDS);
            assertEquals(java.util.Set.of(RefreshStatus.ROTATED, RefreshStatus.RECOVERED),
                    java.util.Set.of(one.status(), two.status()));
            String b = one.refreshToken().token();
            assertEquals(b, two.refreshToken().token());
            assertNotEquals(a, b);

            // 2. 模拟响应丢失及 Cookie 已更新两种重试，均不得改变创建时间、续期或多轮换。
            long created = field(key, "currentCreatedAt");
            long ttl = redis.getExpire(key, TimeUnit.MILLISECONDS);
            assertEquals(b, rotate(a, true).refreshToken().token());
            assertEquals(RefreshStatus.AT_ONLY, rotate(b, true).status());
            assertEquals(created, field(key, "currentCreatedAt"));
            assertTrue(redis.getExpire(key, TimeUnit.MILLISECONDS) <= ttl);

            setAge(b, 10000);
            assertEquals(RefreshStatus.REPLAY, rotate(a, true).status());
            assertFalse(redis.hasKey(key));
        }
    }

    @Test
    void historicalReplayUnknownTokenAndAbsoluteDeadline() {
        String a = create();
        String key = key(a);
        setAge(a, 20000);
        String b = rotate(a, true).refreshToken().token();
        setAge(b, 20000);
        redis.opsForHash().put(key, "absExpiresAt", Long.toString(now() + 120_000));
        String c = rotate(b, true).refreshToken().token();
        assertTrue(redis.getExpire(key, TimeUnit.MILLISECONDS) <= 120_000);
        var history = redis.keys("auth:rt:{" + sid(a) + "}:*");
        assertEquals(2, history.size());
        for (String entry : history) {
            assertTrue(redis.getExpire(entry, TimeUnit.MILLISECONDS) > 0);
        }
        String historyB = "auth:rt:{" + sid(b) + "}:" + sessions.prepareRefresh(b).submittedHash();
        assertTrue(redis.getExpire(historyB, TimeUnit.MILLISECONDS) <= 120_000);
        assertEquals(RefreshStatus.INVALID, rotate(sid(c) + "." + "Z".repeat(43), false).status());
        assertTrue(redis.hasKey(key));
        assertEquals(RefreshStatus.REPLAY, rotate(a, true).status());
        assertFalse(redis.hasKey(key));

        String logout = create();
        setAge(logout, 20000);
        String successor = rotate(logout, true).refreshToken().token();
        setAge(successor, 20000);
        rotate(successor, true);
        String oldHistory = "auth:rt:{" + sid(logout) + "}:" + sessions.prepareRefresh(logout).submittedHash();
        redis.expire(oldHistory, Duration.ZERO);
        assertEquals(RefreshStatus.INVALID, rotate(logout, true).status());
        assertTrue(redis.hasKey(key(logout)));
        sessions.revoke(successor);
        assertFalse(redis.hasKey(key(logout)));

        String expired = create();
        redis.expire(key(expired), Duration.ZERO);
        assertNull(sessions.prepareRefresh(expired).userId());
    }

    @Test
    void refreshHttpUsesCookieAndRejectsDisabledAccount() throws Exception {
        var users = Mockito.mock(UserRepository.class);
        var user = new User();
        user.setId(42L);
        user.setUsername("alice");
        user.setStatus(1);
        Mockito.when(users.findById(42L)).thenReturn(Optional.of(user));
        var service = new UserService(users, Mockito.mock(LoginSecurityService.class), TestJwtKeys.accessTokens(), sessions);
        var mvc = MockMvcBuilders.standaloneSetup(new UserController(service, sessions, false))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        String a = create();
        String path = "/api/user/auth/refresh";
        mvc.perform(post(path).cookie(new Cookie("refresh_token", a)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.userId").value("42"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        setAge(a, 20000);
        var response = mvc.perform(post(path).cookie(new Cookie("refresh_token", a)))
                .andExpect(status().isOk()).andExpect(header().exists("Set-Cookie"))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse();
        String b = response.getHeader("Set-Cookie").split(";", 2)[0].substring("refresh_token=".length());
        var recovered = mvc.perform(post(path).cookie(new Cookie("refresh_token", a)))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertTrue(recovered.getHeader("Set-Cookie").startsWith("refresh_token=" + b + ";"));

        user.setStatus(0);
        mvc.perform(post(path).cookie(new Cookie("refresh_token", sid(b) + "." + "Z".repeat(43))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("REFRESH_TOKEN_INVALID"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        assertTrue(redis.hasKey(key(b)));
        var disabled = mvc.perform(post(path).cookie(new Cookie("refresh_token", b)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"))
                .andReturn().getResponse();
        assertTrue(disabled.getHeader("Set-Cookie").contains("Max-Age=0"));
        assertFalse(redis.hasKey(key(b)));
    }

    private String create() {
        String token = sessions.create(42L).token();
        createdSids.add(sid(token));
        return token;
    }

    private RefreshSessionService.RefreshOutcome rotate(String token, boolean enabled) {
        return sessions.rotate(sessions.prepareRefresh(token), enabled);
    }

    private void setAge(String token, long ageMillis) {
        redis.opsForHash().put(key(token), "currentCreatedAt", Long.toString(now() - ageMillis));
    }

    private long now() {
        return redis.execute((RedisCallback<Long>) connection -> connection.serverCommands().time());
    }

    private long field(String key, String field) {
        return Long.parseLong(redis.opsForHash().get(key, field).toString());
    }

    private static String sid(String token) { return token.substring(0, token.indexOf('.')); }

    private static String key(String token) { return "auth:session:{" + sid(token) + "}"; }
}
