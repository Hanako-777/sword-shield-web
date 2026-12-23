package com.swordshield.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessResourceFailureException;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import com.swordshield.user.domain.User;
import com.swordshield.user.repository.UserRepository;
import com.swordshield.user.service.LoginSecurityService;
import com.swordshield.user.service.RefreshSessionService;
import com.swordshield.user.service.UserService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import com.swordshield.common.GlobalExceptionHandler;
import com.swordshield.common.TraceIdFilter;
import com.swordshield.user.controller.UserController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.mockito.Mockito;

import java.util.Optional;

public class UserServiceTest {
    private static RefreshSessionService refreshSessions() {
        var sessions = Mockito.mock(RefreshSessionService.class);
        Mockito.when(sessions.create(Mockito.anyLong())).thenReturn(new RefreshSessionService.IssuedRefreshToken(
                "test-cookie", java.time.Duration.ofDays(7)));
        return sessions;
    }

    @Test
    void testRegisterAndLogin() throws Exception {
        UserRepository repo = Mockito.mock(UserRepository.class);
        LoginSecurityService loginSecurityService = Mockito.mock(LoginSecurityService.class);
        Mockito.when(repo.findByUsername("alice")).thenReturn(Optional.empty());
        Mockito.when(repo.save(Mockito.any(User.class))).thenAnswer(inv -> {
            User saved = inv.getArgument(0);
            saved.setId(1L);
            return saved;
        });

        UserService service = new UserService(repo, loginSecurityService, TestJwtKeys.accessTokens(), refreshSessions());
        var created = service.register("alice", "p@ss", "127.0.0.1").response();
        Assertions.assertEquals("1", created.user().userId());
        var jwt = TestJwtKeys.decoder().decode(created.accessToken());
        Assertions.assertEquals("1", jwt.getSubject());
        Assertions.assertEquals("sword-shield-identity", jwt.getClaimAsString("iss"));
        Assertions.assertEquals(java.util.List.of("sword-shield-portal-api"), jwt.getAudience());
        Assertions.assertEquals(600, java.time.Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).getSeconds());

        User u = new User();
        u.setId(1L);
        u.setUsername("alice");
        u.setStatus(1);
        u.setPasswordHash(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("p@ss"));
        Mockito.when(repo.findByUsername("alice")).thenReturn(Optional.of(u));

        String token = service.login("alice", "p@ss", "127.0.0.1").response().accessToken();
        String sub = TestJwtKeys.decoder().decode(token).getSubject();
        Assertions.assertEquals("1", sub);
    }

    /** 用真实控制器、校验器和异常处理器核对注册、字段错误与登录失败。 */
    @Test
    void userHttpContract() throws Exception {
        // 1. 只替换存储依赖，保留实际加密、发证和 HTTP 序列化。
        UserRepository users = Mockito.mock(UserRepository.class);
        Mockito.when(users.save(Mockito.any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(42L);
            return user;
        });
        var sessions = refreshSessions();
        UserService service = new UserService(users, Mockito.mock(LoginSecurityService.class), TestJwtKeys.accessTokens(), sessions);
        var mvc = MockMvcBuilders.standaloneSetup(new UserController(service, sessions, false))
                .addFilters(new TraceIdFilter())
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        // 2. 成功直接读取 DTO，包括导航栏所需的可空字段。
        mvc.perform(post("/api/user/auth/register").contentType("application/json")
                        .content("{\"username\":\"ALICE\",\"password\":\"test123\"}"))
                .andExpect(status().isCreated()).andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.user.userId").value("42"))
                .andExpect(jsonPath("$.user.username").value("alice"))
                .andExpect(jsonPath("$.data").doesNotExist());

        // 3. 输入错误与认证失败有不同的状态和错误码。
        var validation = mvc.perform(post("/api/user/auth/login").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.username").value("用户名不能为空"))
                .andExpect(jsonPath("$.errors.password").value("密码不能为空"))
                .andReturn().getResponse();
        var body = new ObjectMapper().readTree(validation.getContentAsByteArray());
        Assertions.assertEquals(body.get("errors").elements().next().asText(), body.get("message").asText());
        mvc.perform(post("/api/user/auth/login").contentType("application/json")
                        .content("{\"username\":\"missing\",\"password\":\"test123\"}"))
                .andExpect(status().isUnauthorized()).andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("用户名或密码错误"));

        mvc.perform(post("/api/user/auth/login").contentType("application/json")
                        .content(new ObjectMapper().writeValueAsString(java.util.Map.of(
                                "username", "alice", "password", "密".repeat(25)))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.password").exists());

        // 4. 框架错误沿用原有状态和 Allow 头。
        mvc.perform(post("/api/user/auth/login").contentType("application/json").content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        mvc.perform(get("/api/user/auth/login"))
                .andExpect(status().isMethodNotAllowed()).andExpect(header().string("Allow", "POST"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));

        // 5. 用户名冲突保留具体提示，数据库系统故障对外只返回安全提示和追踪号。
        Mockito.when(users.findByUsername("alice")).thenReturn(Optional.of(new User()));
        var registration = post("/api/user/auth/register").contentType("application/json")
                .content("{\"username\":\"alice\",\"password\":\"test123\"}");
        mvc.perform(registration).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT")).andExpect(jsonPath("$.message").value("用户名已存在"));
        Mockito.when(users.findByUsername("alice")).thenThrow(new DataAccessResourceFailureException("private-db-host"));
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        mvc.perform(registration.header("X-Trace-Id", traceId))
                .andExpect(status().isInternalServerError()).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("X-Trace-Id", traceId)).andExpect(jsonPath("$.traceId").value(traceId))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR")).andExpect(jsonPath("$.message").value("服务器内部错误"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private-db-host"))));
    }

    /** 禁用判断发生在密码验证之后，登录保护失败时不读取账号或签发令牌。 */
    @Test
    void disabledAccountAndUnavailableLoginProtection() {
        UserRepository repo = Mockito.mock(UserRepository.class);
        LoginSecurityService protection = Mockito.mock(LoginSecurityService.class);
        UserService service = new UserService(repo, protection, Mockito.mock(com.swordshield.user.service.AccessTokenService.class), refreshSessions());
        var portal = LoginSecurityService.AccountType.PORTAL;

        Mockito.doThrow(new org.springframework.data.redis.RedisConnectionFailureException("Redis unavailable"))
                .when(protection).beforeLogin(portal, "alice", "127.0.0.1");
        Assertions.assertThrows(org.springframework.data.redis.RedisConnectionFailureException.class,
                () -> service.login("alice", "test123", "127.0.0.1"));
        Mockito.verifyNoInteractions(repo);

        Mockito.reset(protection);
        User disabled = new User();
        disabled.setId(42L);
        disabled.setUsername("alice");
        disabled.setStatus(0);
        disabled.setPasswordHash(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("test123"));
        Mockito.when(repo.findByUsername("alice")).thenReturn(Optional.of(disabled));

        var error = Assertions.assertThrows(com.swordshield.common.BusinessException.class,
                () -> service.login("alice", "test123", "127.0.0.1"));
        Assertions.assertEquals(com.swordshield.common.ErrorCode.ACCOUNT_DISABLED, error.error);
        Mockito.verify(protection, Mockito.never()).recordFailure(portal, "alice");
        Mockito.verify(protection, Mockito.never()).clearFailures(portal, "alice");
    }
}
