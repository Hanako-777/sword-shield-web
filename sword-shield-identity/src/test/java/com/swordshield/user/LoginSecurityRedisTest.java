package com.swordshield.user;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import com.swordshield.user.service.LoginSecurityService;
import com.swordshield.user.service.LoginSecurityService.AccountType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 通过独立测试 Redis 验证真实 Lua、过期时间和登录保护策略。 */
@EnabledIfSystemProperty(named = "login.test.redis.port", matches = "[0-9]+")
class LoginSecurityRedisTest {

    @Test
    void requestLimitsAndAccountLockExpireIndependently() throws InterruptedException {
        // 1. 连接独立测试 Redis，配置短失败窗口和锁定时长，避免等待十五分钟。
        int port = Integer.parseInt(System.getProperty("login.test.redis.port"));
        var factory = new LettuceConnectionFactory("127.0.0.1", port);
        factory.afterPropertiesSet();
        try {
            var redis = new StringRedisTemplate(factory);
            var security = new LoginSecurityService(redis, 2, 2, 1, 4);
            String username = UUID.randomUUID().toString().replace("-", "");
            String ip = "192.0.2.41";
            String portalIp = "auth:login:portal:ip:" + ip;
            String adminIp = "auth:login:admin:ip:" + ip;
            String failureKey = "auth:login:portal:failed:" + username;
            try {
                // 2. 注册和登录消耗同一个 IP 限额，管理端单独统计。
                security.checkIpRate(AccountType.PORTAL, ip);
                security.beforeLogin(AccountType.PORTAL, username, ip);
                assertEquals(ErrorCode.TOO_MANY_REQUESTS, assertThrows(BusinessException.class,
                        () -> security.beforeLogin(AccountType.PORTAL, username, ip)).error);
                security.checkIpRate(AccountType.ADMIN, ip);
                assertTrue(redis.getExpire(portalIp, TimeUnit.SECONDS) > 0);

                // 3. 到达失败阈值后将 TTL 更新为锁定期；锁定不依赖请求 IP。
                security.recordFailure(AccountType.PORTAL, username);
                assertTrue(redis.getExpire(failureKey, TimeUnit.MILLISECONDS) > 0);
                security.recordFailure(AccountType.PORTAL, username);
                assertTrue(redis.getExpire(failureKey, TimeUnit.MILLISECONDS) > 2_000);
                assertEquals(ErrorCode.TOO_MANY_REQUESTS, assertThrows(BusinessException.class,
                        () -> security.beforeLogin(AccountType.PORTAL, username, "192.0.2.42")).error);
                security.beforeLogin(AccountType.ADMIN, username, "192.0.2.42");

                // 4. 真实 Redis 到期后重新允许登录，成功后只清理失败记录。
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while (Boolean.TRUE.equals(redis.hasKey(failureKey)) && System.nanoTime() < deadline) {
                    Thread.sleep(100);
                }
                assertFalse(Boolean.TRUE.equals(redis.hasKey(failureKey)));
                security.beforeLogin(AccountType.PORTAL, username, "192.0.2.43");
                security.recordFailure(AccountType.PORTAL, username);
                security.clearFailures(AccountType.PORTAL, username);
                assertFalse(Boolean.TRUE.equals(redis.hasKey(failureKey)));
                assertEquals("1", redis.opsForValue().get("auth:login:portal:ip:192.0.2.43"));
            } finally {
                // 只清理此测试创建的 key。
                redis.delete(java.util.List.of(portalIp, adminIp, failureKey,
                        "auth:login:portal:ip:192.0.2.42", "auth:login:admin:ip:192.0.2.42",
                        "auth:login:portal:ip:192.0.2.43"));
            }
        } finally {
            factory.destroy();
        }
    }
}
