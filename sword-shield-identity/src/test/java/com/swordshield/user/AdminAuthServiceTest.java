package com.swordshield.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swordshield.common.ForbiddenException;
import com.swordshield.user.controller.AdminAuthController;
import com.swordshield.user.domain.AdminUser;
import com.swordshield.user.repository.AdminUserRepository;
import com.swordshield.user.service.AdminAuthService;
import com.swordshield.user.service.LoginSecurityService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.*;

public class AdminAuthServiceTest {

    private AdminUserRepository adminRepo;
    private LoginSecurityService loginSecurityService;
    private StringRedisTemplate redis;
    private AdminAuthService service;

    private final Map<String, String> kvStore = new HashMap<>();
    private final Map<String, Set<String>> setStore = new HashMap<>();

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        adminRepo = Mockito.mock(AdminUserRepository.class);
        loginSecurityService = Mockito.mock(LoginSecurityService.class);
        redis = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        SetOperations<String, String> setOps = Mockito.mock(SetOperations.class);

        Mockito.when(redis.opsForValue()).thenReturn(valueOps);
        Mockito.when(redis.opsForSet()).thenReturn(setOps);

        Mockito.doAnswer(inv -> {
            kvStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(Mockito.anyString(), Mockito.anyString(), Mockito.any(Duration.class));

        Mockito.when(valueOps.get(Mockito.anyString())).thenAnswer(inv -> kvStore.get(inv.getArgument(0)));

        Mockito.when(setOps.add(Mockito.anyString(), Mockito.any(String[].class))).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            Object[] raw = inv.getRawArguments();
            Set<String> target = setStore.computeIfAbsent(key, k -> new HashSet<>());
            if (raw.length > 1 && raw[1] instanceof Object[] arr) {
                for (Object v : arr) target.add(String.valueOf(v));
                return (long) arr.length;
            }
            for (int i = 1; i < raw.length; i++) target.add(String.valueOf(raw[i]));
            return (long) (raw.length - 1);
        });
        Mockito.when(setOps.members(Mockito.anyString())).thenAnswer(inv -> setStore.getOrDefault(inv.getArgument(0), Set.of()));
        Mockito.when(setOps.remove(Mockito.anyString(), Mockito.any(Object[].class))).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            Object[] raw = inv.getRawArguments();
            Set<String> s = setStore.get(key);
            if (s != null) {
                if (raw.length > 1 && raw[1] instanceof Object[] arr) {
                    for (Object v : arr) s.remove(String.valueOf(v));
                } else {
                    for (int i = 1; i < raw.length; i++) s.remove(String.valueOf(raw[i]));
                }
            }
            return 1L;
        });

        Mockito.when(redis.delete(Mockito.anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            boolean removed = kvStore.remove(key) != null || setStore.remove(key) != null;
            return removed;
        });
        Mockito.when(redis.delete(Mockito.anyCollection())).thenAnswer(inv -> {
            Collection<String> keys = inv.getArgument(0);
            long count = 0;
            for (String key : keys) {
                if (kvStore.remove(key) != null || setStore.remove(key) != null) count++;
            }
            return count;
        });

        service = new AdminAuthService(
                adminRepo,
                loginSecurityService,
                redis,
                new ObjectMapper(),
                "http://localhost:5173,http://localhost:8080"
        );
    }

    @Test
    void testLoginValidateCsrfOriginDisableAndLogout() throws Exception {
        AdminUser admin = new AdminUser();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setNickname("系统管理员");
        admin.setStatus(1);
        admin.setPasswordHash(new BCryptPasswordEncoder().encode("admin123"));

        Mockito.when(adminRepo.findByUsername("admin")).thenReturn(Optional.of(admin));
        Mockito.when(adminRepo.findById(1L)).thenReturn(Optional.of(admin));

        // 1. 正常登录（白名单 Origin）
        AdminAuthService.AdminLoginResult loginRes = service.login("admin", "admin123", "127.0.0.1", "http://localhost:5173");
        Assertions.assertNotNull(loginRes.sessionId());
        Assertions.assertNotNull(loginRes.csrfToken());

        // 2. GET 校验无需 CSRF Token
        Mockito.clearInvocations(redis);
        Map<String, Object> getRes = service.validateSession(loginRes.sessionId(), "GET", null, null, true);
        Assertions.assertEquals("1", getRes.get("adminId"));
        Mockito.verify(redis).expire("ss:admin:session:" + loginRes.sessionId(), Duration.ofHours(8));
        Mockito.verify(redis).expire("ss:admin:sessions:1", Duration.ofHours(24));

        // 3. POST 缺少/错误 CSRF Token 拒绝
        Assertions.assertThrows(ForbiddenException.class, () ->
                service.validateSession(loginRes.sessionId(), "POST", "wrong-csrf", "http://localhost:5173", true));

        // 4. POST 非法 Origin 拒绝
        Assertions.assertThrows(ForbiddenException.class, () ->
                service.validateSession(loginRes.sessionId(), "POST", loginRes.csrfToken(), "https://evil.com", true));

        // 5. POST 正确 Origin + 正确 CSRF Token 放行
        Map<String, Object> postRes = service.validateSession(
                loginRes.sessionId(), "POST", loginRes.csrfToken(), "http://localhost:5173", true);
        Assertions.assertEquals(List.of("ADMIN"), postRes.get("roles"));

        // 6. 禁用管理员后下一次校验立即失效并清理 Redis 会话
        admin.setStatus(0);
        MockMvcBuilders.standaloneSetup(new AdminAuthController(service, false)).build()
                .perform(post("/internal/admin/session/validate")
                        .cookie(new Cookie("admin_session", loginRes.sessionId()))
                        .header("X-Original-Method", "PUT")
                        .header("X-CSRF-Token", loginRes.csrfToken())
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data.reason").value("ADMIN_ACCOUNT_DISABLED"));
        Assertions.assertTrue(kvStore.isEmpty());

        // 7. 恢复启用重新登录 -> 登出校验 CSRF -> 登出后会话立即失效
        admin.setStatus(1);
        AdminAuthService.AdminLoginResult loginRes2 = service.login("admin", "admin123", "127.0.0.1", "http://localhost:5173");
        Assertions.assertThrows(ForbiddenException.class, () ->
                service.logout(loginRes2.sessionId(), "bad-csrf", "http://localhost:5173"));
        service.logout(loginRes2.sessionId(), loginRes2.csrfToken(), "http://localhost:5173");
        Assertions.assertThrows(SecurityException.class, () ->
                service.validateSession(loginRes2.sessionId(), "GET", null, null, true));
    }
}
