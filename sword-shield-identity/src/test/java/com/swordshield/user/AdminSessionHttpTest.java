package com.swordshield.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.swordshield.user.domain.AdminUser;
import com.swordshield.user.repository.AdminUserRepository;
import com.swordshield.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 使用真实 HTTP、MySQL 和 Redis 验证 Spring Session 与 Spring Security 的配合。 */
@EnabledIfSystemProperty(named = "session.test.mysql.port", matches = "[0-9]+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.nacos.discovery.enabled=false",
        "spring.cloud.nacos.config.enabled=false",
        "spring.cloud.sentinel.enabled=false",
        "dubbo.registry.address=N/A",
        "management.tracing.sampling.probability=0"
})
class AdminSessionHttpTest {
    @LocalServerPort
    private int port;

    @Autowired
    private AdminUserRepository admins;
    @Autowired
    private UserRepository users;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient client = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void configureStores(DynamicPropertyRegistry properties) {
        properties.add("app.security.refresh.hmac-key", () -> RefreshSessionRedisTest.TEST_HMAC_KEY);
        properties.add("app.jwt.public-key-location", () -> TestJwtKeys.PUBLIC_KEY.toUri().toString());
        properties.add("app.jwt.private-key-location", () -> TestJwtKeys.PRIVATE_KEY.toUri().toString());
        properties.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:"
                + System.getProperty("session.test.mysql.port")
                + "/sword_shield?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai");
        properties.add("spring.datasource.username", () -> "root");
        properties.add("spring.datasource.password", () -> System.getProperty("session.test.mysql.password"));
        properties.add("spring.data.redis.url", () -> "redis://127.0.0.1:"
                + System.getProperty("login.test.redis.port"));
    }

    @Test
    void loginRestoreRenewInvalidateAndLogout() throws Exception {
        // 1. 准备真实账号，并验证没有会话时 me 不会产生新 Cookie。
        String username = "admin_" + UUID.randomUUID().toString().replace("-", "");
        AdminUser admin = new AdminUser();
        admin.setUsername(username);
        admin.setPasswordHash(new BCryptPasswordEncoder().encode("Secret123"));
        admin.setStatus(1);
        admin.setCreatedAt(Instant.now());
        admin.setUpdatedAt(Instant.now());
        admins.save(admin);
        try {
            var anonymous = send("GET", "/api/admin/auth/me", null, null, null);
            assertEquals(401, anonymous.statusCode());
            assertEquals("ADMIN_SESSION_INVALID", json(anonymous).get("code").asText());
            assertTrue(anonymous.headers().firstValue("Set-Cookie").isEmpty());

            // 2. 登录，核对 Cookie、会话有效期和刷新后获得同一会话的可用掩码 Token。
            String credentials = objectMapper.writeValueAsString(java.util.Map.of("username", username, "password", "Secret123"));
            var login = send("POST", "/api/admin/auth/login", credentials, null, null);
            assertEquals(200, login.statusCode(), login.body());
            String firstCookie = cookie(login);
            String cookieHeader = login.headers().firstValue("Set-Cookie").orElseThrow();
            assertTrue(cookieHeader.contains("Path=/api"));
            assertTrue(cookieHeader.contains("HttpOnly"));
            assertTrue(cookieHeader.contains("SameSite=Lax"));
            assertFalse(cookieHeader.contains("Max-Age"));
            String firstKey = sessionKey(firstCookie);
            assertTrue(redis.getExpire(firstKey, TimeUnit.SECONDS) > 28_700);
            String csrf = json(login).get("csrfToken").asText();

            redis.expire(firstKey, Duration.ofMinutes(1));
            var me = send("GET", "/api/admin/auth/me", null, firstCookie, null);
            assertEquals(200, me.statusCode(), me.body());
            assertEquals(admin.getId().toString(), json(me).get("admin").get("adminId").asText());
            String restoredCsrf = json(me).get("csrfToken").asText();
            assertTrue(redis.getExpire(firstKey, TimeUnit.SECONDS) > 28_700);

            // 3. 框架拒绝错误 Token，同一会话先后获得的掩码 Token 均有效。
            redis.expire(firstKey, Duration.ofMinutes(1));
            assertEquals(403, send("POST", "/internal/admin/auth/verify", null, firstCookie, "wrong").statusCode());
            assertTrue(redis.getExpire(firstKey, TimeUnit.SECONDS) > 28_700);
            assertEquals(200, send("POST", "/internal/admin/auth/verify", null, firstCookie, csrf).statusCode());
            assertEquals(200, send("POST", "/internal/admin/auth/verify", null, firstCookie, restoredCsrf).statusCode());

            // 4. 重新登录销毁浏览器旧会话，账号禁用后也销毁当前有效会话。
            var loginAgain = send("POST", "/api/admin/auth/login", credentials, firstCookie, null);
            assertEquals(200, loginAgain.statusCode(), loginAgain.body());
            String secondCookie = cookie(loginAgain);
            assertNotEquals(firstCookie, secondCookie);
            assertFalse(Boolean.TRUE.equals(redis.hasKey(firstKey)));
            assertEquals(401, send("GET", "/api/admin/auth/me", null, firstCookie, null).statusCode());
            admin.setStatus(0);
            admins.save(admin);
            var disabled = send("GET", "/internal/admin/auth/verify", null, secondCookie, null);
            assertEquals(403, disabled.statusCode());
            assertEquals("ACCOUNT_DISABLED", json(disabled).get("code").asText());
            assertFalse(Boolean.TRUE.equals(redis.hasKey(sessionKey(secondCookie))));
            var disabledLogin = send("POST", "/api/admin/auth/login", credentials, null, null);
            assertEquals(403, disabledLogin.statusCode());
            assertEquals("ACCOUNT_DISABLED", json(disabledLogin).get("code").asText());

            // 5. 有效会话退出需要 CSRF，退出和重复退出均清除 Cookie。
            admin.setStatus(1);
            admins.save(admin);
            var fresh = send("POST", "/api/admin/auth/login", credentials, null, null);
            String freshCookie = cookie(fresh);
            String freshCsrf = json(fresh).get("csrfToken").asText();
            assertEquals(403, send("POST", "/api/admin/auth/logout", null, freshCookie, "wrong").statusCode());
            assertEquals(204, send("POST", "/api/admin/auth/logout", null, freshCookie, freshCsrf).statusCode());
            assertFalse(Boolean.TRUE.equals(redis.hasKey(sessionKey(freshCookie))));
            var repeated = send("POST", "/api/admin/auth/logout", null, freshCookie, null);
            assertEquals(204, repeated.statusCode());
            assertTrue(repeated.headers().firstValue("Set-Cookie").orElseThrow().contains("Max-Age=0"));

            // 6. 验证真实 Redis 过期后拒绝请求，且无会话的普通注册不发管理员 Cookie。
            var last = send("POST", "/api/admin/auth/login", credentials, null, null);
            String lastCookie = cookie(last);
            redis.expire(sessionKey(lastCookie), Duration.ofMillis(10));
            Thread.sleep(60);
            assertEquals(401, send("GET", "/api/admin/auth/me", null, lastCookie, null).statusCode());
            var portal = send("POST", "/api/user/auth/register", credentials, null, null);
            assertEquals(201, portal.statusCode(), portal.body());
            assertTrue(portal.headers().allValues("Set-Cookie").stream().noneMatch(value -> value.startsWith("admin_session=")));
        } finally {
            admins.deleteById(admin.getId());
            users.findByUsername(username).ifPresent(users::delete);
        }
    }

    /** 发出真实 HTTP 请求，Cookie 由测试明确传递，便于重放旧会话。 */
    private HttpResponse<String> send(String method, String path, String body, String sessionCookie, String csrf)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) request.header("Content-Type", "application/json");
        if (sessionCookie != null) request.header("Cookie", sessionCookie);
        if (csrf != null) request.header("X-CSRF-Token", csrf);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode json(HttpResponse<String> response) throws Exception {
        return objectMapper.readTree(response.body());
    }

    private static String cookie(HttpResponse<String> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static String sessionKey(String cookie) {
        String id = new String(Base64.getDecoder().decode(cookie.substring(cookie.indexOf('=') + 1)), StandardCharsets.UTF_8);
        return "auth:admin:sessions:" + id;
    }
}
