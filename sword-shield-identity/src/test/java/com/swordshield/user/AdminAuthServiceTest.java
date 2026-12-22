package com.swordshield.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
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

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        adminRepo = Mockito.mock(AdminUserRepository.class);
        loginSecurityService = Mockito.mock(LoginSecurityService.class);
        redis = Mockito.mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
        Mockito.when(redis.opsForValue()).thenReturn(valueOps);

        Mockito.doAnswer(inv -> {
            kvStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(Mockito.anyString(), Mockito.anyString(), Mockito.any(Duration.class));

        Mockito.when(valueOps.get(Mockito.anyString())).thenAnswer(inv -> kvStore.get(inv.getArgument(0)));

        Mockito.when(redis.delete(Mockito.anyString())).thenAnswer(inv -> kvStore.remove(inv.getArgument(0)) != null);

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
        var getRes = service.validateSession(loginRes.sessionId(), "GET", null, null, true);
        Assertions.assertEquals("1", getRes.adminId());
        Mockito.verify(redis).expire("ss:admin:session:" + loginRes.sessionId(), Duration.ofHours(8));

        // 3. POST 缺少/错误 CSRF Token 拒绝
        BusinessException badCsrf = Assertions.assertThrows(BusinessException.class, () ->
                service.validateSession(loginRes.sessionId(), "POST", "wrong-csrf", "http://localhost:5173", true));
        Assertions.assertEquals(ErrorCode.CSRF_INVALID, badCsrf.error);

        // 4. POST 非法 Origin 拒绝
        BusinessException badOrigin = Assertions.assertThrows(BusinessException.class, () ->
                service.validateSession(loginRes.sessionId(), "POST", loginRes.csrfToken(), "https://evil.com", true));
        Assertions.assertEquals(ErrorCode.FORBIDDEN, badOrigin.error);
        Assertions.assertEquals("请求来源不可信", badOrigin.getMessage());

        // 5. POST 正确 Origin + 正确 CSRF Token 放行
        var postRes = service.validateSession(
                loginRes.sessionId(), "POST", loginRes.csrfToken(), "http://localhost:5173", true);
        Assertions.assertEquals(List.of("ADMIN"), postRes.roles());

        // 6. 第二台设备登录。禁用后第一台设备再次请求，只删除第一台的会话。
        AdminAuthService.AdminLoginResult secondDevice = service.login(
                "admin", "admin123", "127.0.0.1", "http://localhost:5173");
        var mvc = MockMvcBuilders.standaloneSetup(new AdminAuthController(service, false))
                .setControllerAdvice(new com.swordshield.common.GlobalExceptionHandler()).build();
        mvc.perform(get("/api/admin/auth/me").cookie(new Cookie("admin_session", loginRes.sessionId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.admin.adminId").value("1"))
                .andExpect(jsonPath("$.csrfToken").value(loginRes.csrfToken()));
        admin.setStatus(0);
        mvc.perform(put("/internal/admin/auth/verify")
                        .cookie(new Cookie("admin_session", loginRes.sessionId()))
                        .header("X-CSRF-Token", loginRes.csrfToken())
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
        Assertions.assertEquals(Set.of("ss:admin:session:" + secondDevice.sessionId()), kvStore.keySet());

        // 6.5 账号禁用后使用正确密码登录返回 ACCOUNT_DISABLED，且不计入密码失败锁定。
        BusinessException disabledLogin = Assertions.assertThrows(BusinessException.class, () ->
                service.login("admin", "admin123", "127.0.0.1", "http://localhost:5173"));
        Assertions.assertEquals(ErrorCode.ACCOUNT_DISABLED, disabledLogin.error);
        Mockito.verify(loginSecurityService, Mockito.never()).onLoginFailure(Mockito.anyString(), Mockito.anyString());

        // 7. 重新启用后，第二台设备沿用未到期的会话，第一台设备需要重新登录。
        admin.setStatus(1);
        var restored = service.validateSession(secondDevice.sessionId(), "GET", null, null, true);
        Assertions.assertEquals("1", restored.adminId());
        BusinessException removedSession = Assertions.assertThrows(BusinessException.class, () ->
                service.validateSession(loginRes.sessionId(), "GET", null, null, true));
        Assertions.assertEquals(ErrorCode.ADMIN_SESSION_INVALID, removedSession.error);

        // 8. 第二台设备退出时校验 CSRF，退出后会话立即失效。
        BusinessException badLogoutCsrf = Assertions.assertThrows(BusinessException.class, () ->
                service.logout(secondDevice.sessionId(), "bad-csrf", "http://localhost:5173"));
        Assertions.assertEquals(ErrorCode.CSRF_INVALID, badLogoutCsrf.error);
        mvc.perform(post("/api/admin/auth/logout")
                        .cookie(new Cookie("admin_session", secondDevice.sessionId()))
                        .header("X-CSRF-Token", secondDevice.csrfToken())
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isNoContent())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));
        BusinessException loggedOutSession = Assertions.assertThrows(BusinessException.class, () ->
                service.validateSession(secondDevice.sessionId(), "GET", null, null, true));
        Assertions.assertEquals(ErrorCode.ADMIN_SESSION_INVALID, loggedOutSession.error);
        Mockito.verify(redis, Mockito.never()).opsForSet();
    }
}
