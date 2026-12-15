package com.swordshield.user.controller;

import com.swordshield.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Identity 模块存储依赖故障异常处理器。
 *
 * <p>集中处理认证流程中明确的数据库与 Redis 连接失败、资源不可用及查询超时，
 * 对外返回 503 {@link ErrorCode#AUTH_SERVICE_UNAVAILABLE}，避免将其他数据访问错误误判为服务不可用。
 */
@RestControllerAdvice
// 高于公共 GlobalExceptionHandler 的优先级，确保明确依赖故障先于兜底 500 处理器匹配。
@Order(Ordered.HIGHEST_PRECEDENCE)
public class IdentityDependencyExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(IdentityDependencyExceptionHandler.class);

    /**
     * 处理明确的认证存储依赖连接失败、资源不可用与超时异常。
     *
     * @param exception 底层数据库或 Redis 不可用异常
     * @return HTTP 503 的 AUTH_SERVICE_UNAVAILABLE ProblemDetail
     */
    // DataAccessResourceFailureException 已覆盖 RedisConnectionFailureException 与 CannotGetJdbcConnectionException；
    // CannotCreateTransactionException 覆盖数据库宕机时 JPA 获取连接开启事务失败；
    // QueryTimeoutException 覆盖数据库查询超时与 Redis 命令超时；不捕获 DataAccessException 或 TransientDataAccessException。
    @ExceptionHandler({
            DataAccessResourceFailureException.class,
            QueryTimeoutException.class,
            CannotCreateTransactionException.class
    })
    public ProblemDetail handleDependencyUnavailable(Exception exception) {
        // 1. 记录原始异常与堆栈，自动复用当前 MDC 中的 TraceId，不记录任何认证凭证。
        log.error("认证依赖服务访问失败", exception);

        // 2. 向客户端返回安全的通用 503 提示，保留浏览器登录状态以便稍后重试。
        return ErrorCode.AUTH_SERVICE_UNAVAILABLE.problem();
    }
}
