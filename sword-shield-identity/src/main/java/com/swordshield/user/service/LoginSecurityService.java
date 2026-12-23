package com.swordshield.user.service;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/** 用户端和管理端分别实施 IP 限流及账号登录失败锁定。 */
@Service
public class LoginSecurityService {
    public enum AccountType { PORTAL, ADMIN }

    private static final DefaultRedisScript<Long> IP_RATE = script("redis/login-ip-rate.lua");
    private static final DefaultRedisScript<Long> RECORD_FAILURE = script("redis/login-failure.lua");

    private final StringRedisTemplate redis;
    private final int ipPerMinuteLimit;
    private final int userMaxFailures;
    private final long userWindowSeconds;
    private final long userLockSeconds;

    public LoginSecurityService(
            StringRedisTemplate redis,
            @Value("${app.security.login.rate-limit.ip-per-minute}") int ipPerMinuteLimit,
            @Value("${app.security.login.lock.user-max-failures}") int userMaxFailures,
            @Value("${app.security.login.lock.user-window-seconds}") long userWindowSeconds,
            @Value("${app.security.login.lock.user-lock-seconds}") long userLockSeconds) {
        this.redis = redis;
        this.ipPerMinuteLimit = ipPerMinuteLimit;
        this.userMaxFailures = userMaxFailures;
        this.userWindowSeconds = userWindowSeconds;
        this.userLockSeconds = userLockSeconds;
    }

    /** 登录前先检查 IP 请求次数，再判断账号是否已被临时锁定。 */
    public void beforeLogin(AccountType accountType, String username, String clientIp) {
        checkIpRate(accountType, clientIp);
        String failures = redis.opsForValue().get(failureKey(accountType, username));
        if (failures != null && Long.parseLong(failures) >= userMaxFailures) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "登录失败次数过多，请稍后再试");
        }
    }

    /** 登录和注册共享用户端的 IP 请求次数，超过固定窗口的上限时拒绝请求。 */
    public void checkIpRate(AccountType accountType, String clientIp) {
        long count = redis.execute(IP_RATE, List.of(prefix(accountType) + "ip:" + clientIp));
        if (count > ipPerMinuteLimit) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试");
        }
    }

    /** 仅凭证错误时累计账号失败次数，达到阈值时开始锁定倒计时。 */
    public void recordFailure(AccountType accountType, String username) {
        redis.execute(RECORD_FAILURE, List.of(failureKey(accountType, username)),
                Integer.toString(userMaxFailures), Long.toString(userWindowSeconds), Long.toString(userLockSeconds));
    }

    /** 凭证正确且账号启用后清除失败记录；Redis 异常由全局异常处理返回 500。 */
    public void clearFailures(AccountType accountType, String username) {
        redis.delete(failureKey(accountType, username));
    }

    private static String failureKey(AccountType accountType, String username) {
        return prefix(accountType) + "failed:" + username;
    }

    private static String prefix(AccountType accountType) {
        return "auth:login:" + accountType.name().toLowerCase(Locale.ROOT) + ":";
    }

    private static DefaultRedisScript<Long> script(String resource) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(resource));
        script.setResultType(Long.class);
        return script;
    }
}
