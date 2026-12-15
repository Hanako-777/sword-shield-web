package com.swordshield.user;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import com.swordshield.common.GlobalExceptionHandler;
import com.swordshield.common.TraceIdFilter;
import com.swordshield.user.controller.AdminAuthController;
import com.swordshield.user.controller.IdentityDependencyExceptionHandler;
import com.swordshield.user.controller.UserController;
import com.swordshield.user.domain.User;
import com.swordshield.user.repository.AdminUserRepository;
import com.swordshield.user.repository.UserRepository;
import com.swordshield.user.service.AdminAuthService;
import com.swordshield.user.service.LoginSecurityService;
import com.swordshield.user.service.UserService;
import jakarta.servlet.http.Cookie;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公共异常处理、字段校验分类、Identity 依赖故障优先级与用户名唯一约束冲突的 MVC 契约测试。
 */
class ExceptionHandlingMvcTest {

    /** 验证业务异常、内部异常、框架错误与字段校验错误分类。 */
    @Test
    void commonExceptionAndFieldValidationContract() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .addFilters(new TraceIdFilter())
                // 故意将 GlobalExceptionHandler 放在前面，验证 @Order 优先级仍能让专属处理器先匹配。
                .setControllerAdvice(new GlobalExceptionHandler(), new IdentityDependencyExceptionHandler())
                .build();

        // 1. 直接使用 ErrorCode 默认文案与自定义公开业务提示。
        mvc.perform(get("/probe/business-default"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("USERNAME_EXISTS"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.USERNAME_EXISTS.message));

        mvc.perform(get("/probe/business-custom"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.detail").value("活动已开始，报名已截止"));

        // 2. 内部 IllegalArgumentException 与未知 RuntimeException 统一返回 500，不泄露内部原文。
        mvc.perform(get("/probe/internal-iae"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.INTERNAL_ERROR.message))
                .andExpect(content().string(not(containsString("internal-secret-token"))));

        mvc.perform(get("/probe/unknown-runtime"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("sql-table-name"))));

        // 3. 无效 JSON 与请求参数类型错误保留 400 BAD_REQUEST。
        mvc.perform(post("/probe/validate").contentType("application/json").content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        mvc.perform(get("/probe/typed").param("count", "not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(content().string(not(containsString("not-a-number"))));

        // 4. NotNull / NotBlank / NotEmpty 归类为 REQUIRED，Size / Pattern 归类为 INVALID，且 detail 非空。
        mvc.perform(post("/probe/validate").contentType("application/json")
                        .content("{\"title\":\"   \",\"tags\":[],\"code\":\"a\",\"slug\":\"BAD!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[?(@.field=='activityId')].code", hasItem("REQUIRED")))
                .andExpect(jsonPath("$.errors[?(@.field=='title')].code", hasItem("REQUIRED")))
                .andExpect(jsonPath("$.errors[?(@.field=='tags')].code", hasItem("REQUIRED")))
                .andExpect(jsonPath("$.errors[?(@.field=='code')].code", hasItem("INVALID")))
                .andExpect(jsonPath("$.errors[?(@.field=='slug')].code", hasItem("INVALID")))
                .andExpect(jsonPath("$.errors[?(@.field=='activityId')].detail", hasItem("活动ID不能为空")));

        // 5. 表单参数绑定失败时归类为 INVALID，不暴露提交值与 Java 类型名。
        mvc.perform(post("/probe/bind").param("activityId", "bad-long-secret"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("activityId"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID"))
                .andExpect(jsonPath("$.errors[0].detail").value("字段格式错误"))
                .andExpect(content().string(not(containsString("bad-long-secret"))))
                .andExpect(content().string(not(containsString("java.lang.Long"))));
    }

    /** 验证用户名唯一约束冲突、非用户名完整性错误、以及认证存储依赖故障的 HTTP 状态与日志记录。 */
    @Test
    void identityRegisterConstraintsAndDependencyFailures() throws Exception {
        UserRepository users = Mockito.mock(UserRepository.class);
        UserService service = new UserService(users, Mockito.mock(LoginSecurityService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new UserController(service))
                .addFilters(new TraceIdFilter())
                // 故意先传公共处理器，核对 IdentityDependencyExceptionHandler 实际优先执行。
                .setControllerAdvice(new GlobalExceptionHandler(), new IdentityDependencyExceptionHandler())
                .build();

        Logger depLogger = (Logger) LoggerFactory.getLogger(IdentityDependencyExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        depLogger.addAppender(appender);
        try {
            String payload = "{\"username\":\"alice\",\"password\":\"test123\",\"confirmPassword\":\"test123\"}";

            // 1. 两次密码不一致返回 400 及公开业务提示。
            mvc.perform(post("/api/user/auth/register").contentType("application/json")
                            .content("{\"username\":\"alice\",\"password\":\"test123\",\"confirmPassword\":\"other\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                    .andExpect(jsonPath("$.detail").value("两次输入的密码不一致"));

            // 2. 并发保存触发 MySQL 8 风格 user.uk_username 与直接 uk_username 唯一约束时均返回 409 USERNAME_EXISTS。
            Mockito.doReturn(Optional.empty()).when(users).findByUsername("alice");
            Mockito.doThrow(new DataIntegrityViolationException("duplicate",
                            new ConstraintViolationException("Duplicate entry", new SQLException("Duplicate"), "user.uk_username")))
                    .when(users).save(Mockito.any(User.class));
            mvc.perform(post("/api/user/auth/register").contentType("application/json").content(payload))
                    .andExpect(status().isConflict())
                    .andExpect(header().exists("X-Trace-Id"))
                    .andExpect(jsonPath("$.code").value("USERNAME_EXISTS"));

            Mockito.doThrow(new DataIntegrityViolationException("duplicate",
                            new ConstraintViolationException("Duplicate entry", new SQLException("Duplicate"), "uk_username")))
                    .when(users).save(Mockito.any(User.class));
            mvc.perform(post("/api/user/auth/register").contentType("application/json").content(payload))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("USERNAME_EXISTS"));

            // 3. 其他数据库约束错误和未识别的数据访问错误不误报 409/503，进入公共 500。
            Mockito.doThrow(new DataIntegrityViolationException("other constraint",
                            new ConstraintViolationException("Other constraint", new SQLException("Other"), "user.uk_phone")))
                    .when(users).save(Mockito.any(User.class));
            mvc.perform(post("/api/user/auth/register").contentType("application/json").content(payload))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

            Mockito.doThrow(new InvalidDataAccessApiUsageException("bad query usage"))
                    .when(users).findByUsername("alice");
            mvc.perform(post("/api/user/auth/register").contentType("application/json").content(payload))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

            // 4. 数据库连接失败、Redis 连接失败、查询超时与事务创建失败统一返回 503 并记录原始异常日志。
            for (RuntimeException failure : List.of(
                    new DataAccessResourceFailureException("mysql down"),
                    new RedisConnectionFailureException("redis down"),
                    new QueryTimeoutException("query timeout"),
                    new CannotCreateTransactionException("cannot open connection"))) {
                Mockito.doThrow(failure).when(users).findByUsername("alice");
                mvc.perform(post("/api/user/auth/register").contentType("application/json").content(payload))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(header().exists("X-Trace-Id"))
                        .andExpect(jsonPath("$.code").value("AUTH_SERVICE_UNAVAILABLE"));
            }

            // 5. 管理端恢复会话时遇到 Redis 连接故障同样命中集中处理器返回 503，且不丢失异常日志。
            StringRedisTemplate redis = Mockito.mock(StringRedisTemplate.class);
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> valueOps = Mockito.mock(ValueOperations.class);
            Mockito.when(redis.opsForValue()).thenReturn(valueOps);
            Mockito.when(valueOps.get(Mockito.anyString())).thenThrow(new RedisConnectionFailureException("redis down"));
            AdminAuthService adminAuthService = new AdminAuthService(
                    Mockito.mock(AdminUserRepository.class),
                    Mockito.mock(LoginSecurityService.class),
                    redis,
                    new ObjectMapper(),
                    "http://localhost:5173"
            );
            MockMvc adminMvc = MockMvcBuilders.standaloneSetup(new AdminAuthController(adminAuthService, false))
                    .addFilters(new TraceIdFilter())
                    .setControllerAdvice(new GlobalExceptionHandler(), new IdentityDependencyExceptionHandler())
                    .build();
            adminMvc.perform(get("/api/admin/auth/me").cookie(new Cookie("admin_session", "sid-1")))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().exists("X-Trace-Id"))
                    .andExpect(jsonPath("$.code").value("AUTH_SERVICE_UNAVAILABLE"));

            Assertions.assertEquals(5, appender.list.size());
            Assertions.assertTrue(appender.list.stream().allMatch(event -> event.getThrowableProxy() != null));
        } finally {
            depLogger.detachAppender(appender);
        }
    }

    @RestController
    static class ProbeController {
        @GetMapping("/probe/business-default")
        void businessDefault() {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }

        @GetMapping("/probe/business-custom")
        void businessCustom() {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "活动已开始，报名已截止");
        }

        @GetMapping("/probe/internal-iae")
        void internalIllegalArgument() {
            throw new IllegalArgumentException("internal-secret-token");
        }

        @GetMapping("/probe/unknown-runtime")
        void unknownRuntime() {
            throw new IllegalStateException("sql-table-name");
        }

        @GetMapping("/probe/typed")
        int typed(@RequestParam("count") int count) {
            return count;
        }

        @PostMapping("/probe/validate")
        void validate(@Valid @RequestBody ValidationPayload body) {}

        @PostMapping("/probe/bind")
        void bind(@Valid BindPayload form) {}
    }

    static class ValidationPayload {
        @NotNull(message = "活动ID不能为空")
        public Long activityId;

        @NotBlank(message = "标题不能为空")
        public String title;

        @NotEmpty(message = "标签不能为空")
        public List<String> tags;

        @Size(min = 3, max = 8, message = "编码长度需在 3 到 8 位之间")
        public String code;

        @Pattern(regexp = "^[a-z]+$", message = "标识仅支持小写字母")
        public String slug;
    }

    static class BindPayload {
        private Long activityId;

        public Long getActivityId() {
            return activityId;
        }

        public void setActivityId(Long activityId) {
            this.activityId = activityId;
        }
    }
}
