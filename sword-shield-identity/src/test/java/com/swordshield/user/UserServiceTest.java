package com.swordshield.user;

import com.swordshield.common.JwtUtil;
import com.swordshield.user.domain.User;
import com.swordshield.user.repository.UserRepository;
import com.swordshield.user.service.LoginSecurityService;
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
    @Test
    void testRegisterAndLogin() {
        UserRepository repo = Mockito.mock(UserRepository.class);
        LoginSecurityService loginSecurityService = Mockito.mock(LoginSecurityService.class);
        Mockito.when(repo.findByUsername("alice")).thenReturn(Optional.empty());
        Mockito.when(repo.save(Mockito.any(User.class))).thenAnswer(inv -> {
            User saved = inv.getArgument(0);
            saved.setId(1L);
            return saved;
        });

        UserService service = new UserService(repo, loginSecurityService);
        var created = service.register("alice", "p@ss", "p@ss");
        Assertions.assertEquals("1", created.user().userId());
        Assertions.assertEquals("1", JwtUtil.parseSubject(created.accessToken()));

        User u = new User();
        u.setId(1L);
        u.setUsername("alice");
        u.setPasswordHash(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("p@ss"));
        Mockito.when(repo.findByUsername("alice")).thenReturn(Optional.of(u));

        String token = service.login("alice", "p@ss", "127.0.0.1").accessToken();
        String sub = JwtUtil.parseSubject(token);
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
        UserService service = new UserService(users, Mockito.mock(LoginSecurityService.class));
        var mvc = MockMvcBuilders.standaloneSetup(new UserController(service))
                .addFilters(new TraceIdFilter())
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        // 2. 成功直接读取 DTO，包括导航栏所需的可空字段。
        mvc.perform(post("/api/user/auth/register").contentType("application/json")
                        .content("{\"username\":\"alice\",\"password\":\"test123\",\"confirmPassword\":\"test123\"}"))
                .andExpect(status().isCreated()).andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.user.userId").value("42"))
                .andExpect(jsonPath("$.data").doesNotExist());

        // 3. 输入错误与认证失败有不同的状态和错误码。
        mvc.perform(post("/api/user/auth/login").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").isString());
        mvc.perform(post("/api/user/auth/login").contentType("application/json")
                        .content("{\"username\":\"missing\",\"password\":\"test123\"}"))
                .andExpect(status().isUnauthorized()).andExpect(header().exists("X-Trace-Id"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.status").value(401));
    }
}
