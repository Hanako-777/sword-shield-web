package com.swordshield.gateway.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.swordshield.common.ErrorCode;
import com.swordshield.common.BusinessException;
import org.springframework.http.ProblemDetail;
import com.swordshield.common.TraceUtils;
import com.swordshield.gateway.GatewayTraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.cloud.gateway.support.NotFoundException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

import java.util.concurrent.TimeoutException;

/**
 * 网关错误处理异常处理器
 * 负责处理网关层的异常，统一返回格式化的错误响应
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayErrorWebExceptionHandler implements WebExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);

    private final ObjectMapper objectMapper;
    private final GatewayTraceContext traceContext;

    /**
     * 构造函数
     * @param objectMapper JSON对象映射器，用于序列化响应体
     * @param traceContext 链路追踪上下文，用于获取和设置追踪信息
     */
    public GatewayErrorWebExceptionHandler(ObjectMapper objectMapper, GatewayTraceContext traceContext) {
        this.objectMapper = objectMapper;
        this.traceContext = traceContext;
    }

    /**
     * 处理异常并返回统一格式的错误响应
     * @param exchange 服务器Web交换对象
     * @param ex 抛出的异常对象
     * @return Mono<Void> 异步处理结果
     */
    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        // 1. 仅返回允许公开的错误，不把网络地址和异常文本写入响应。
        ProblemDetail problem = ex instanceof BusinessException failure
                ? failure.error.problem() : ErrorCode.httpProblem(resolveStatus(ex).value());
        logException(exchange, ex, HttpStatus.valueOf(problem.getStatus()), problem.getDetail());
        return writeProblem(exchange, problem);
    }

    /** 在网关异常和安全链中写出相同格式的 HTTP 错误。 */
    Mono<Void> writeProblem(ServerWebExchange exchange, ProblemDetail problem) {
        final byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(problem);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            return Mono.error(exception);
        }
        exchange.getResponse().setStatusCode(HttpStatus.valueOf(problem.getStatus()));
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        exchange.getResponse().getHeaders().setContentLength(bytes.length);
        return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
    }

    /**
     * 记录异常日志，根据状态码级别选择不同的日志级别
     * 同时处理链路追踪ID的设置和清理
     * @param exchange 服务器Web交换对象
     * @param ex 抛出的异常对象
     * @param status HTTP状态码
     * @param message 异常消息
     */
    private void logException(ServerWebExchange exchange, Throwable ex, HttpStatus status, String message) {
        String method = exchange.getRequest().getMethod() == null ? "?" : exchange.getRequest().getMethod().name();
        String path = exchange.getRequest().getURI().getRawPath();

        GatewayTraceContext.TraceInfo traceInfo = traceContext == null ? null : traceContext.ensureTraceInfo(exchange);
        String traceId = traceInfo == null ? null : traceInfo.traceId();
        boolean setTraceId = traceId != null && !traceId.isBlank() && MDC.get(TraceUtils.TRACE_ID_MDC_KEY) == null;
        boolean setOtelTraceId = traceId != null && !traceId.isBlank() && MDC.get(TraceUtils.OTEL_TRACE_ID_MDC_KEY) == null;
        if (setTraceId) {
            MDC.put(TraceUtils.TRACE_ID_MDC_KEY, traceId);
        }
        if (setOtelTraceId) {
            MDC.put(TraceUtils.OTEL_TRACE_ID_MDC_KEY, traceId);
        }
        try {
            if (status.is5xxServerError()) {
                log.error("GW {} {} -> {} {}", method, path, status.value(), message, ex);
                return;
            }
            if (status == HttpStatus.TOO_MANY_REQUESTS) {
                log.warn("GW {} {} -> {} {}", method, path, status.value(), message);
                return;
            }
            if (status == HttpStatus.UNAUTHORIZED || status == HttpStatus.FORBIDDEN) {
                log.info("GW {} {} -> {}", method, path, status.value());
                return;
            }
            log.warn("GW {} {} -> {} {}", method, path, status.value(), message);
        } finally {
            if (setOtelTraceId) {
                MDC.remove(TraceUtils.OTEL_TRACE_ID_MDC_KEY);
            }
            if (setTraceId) {
                MDC.remove(TraceUtils.TRACE_ID_MDC_KEY);
            }
        }
    }

    /**
     * 根据异常类型解析对应的HTTP状态码
     * @param ex 抛出的异常对象
     * @return HttpStatus 对应的HTTP状态码
     */
    private HttpStatus resolveStatus(Throwable ex) {
        if (ex instanceof ResponseStatusException rse) {
            return HttpStatus.valueOf(rse.getStatusCode().value());
        }
        if (ex instanceof NotFoundException nfe) {
            // gateway 找不到服务实例/路由时通常会抛该异常
            org.springframework.http.HttpStatusCode code = nfe.getStatusCode();
            return HttpStatus.valueOf(code == null ? HttpStatus.SERVICE_UNAVAILABLE.value() : code.value());
        }
        if (ex instanceof WebClientRequestException) {
            return HttpStatus.BAD_GATEWAY;
        }
        if (ex instanceof TimeoutException) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        if (hasCause(ex, TimeoutException.class)) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        if (hasCause(ex, java.net.ConnectException.class) || hasCause(ex, java.net.SocketTimeoutException.class)) {
            return HttpStatus.BAD_GATEWAY;
        }
        if (hasCause(ex, io.netty.handler.timeout.ReadTimeoutException.class) ||
                hasCause(ex, io.netty.handler.timeout.WriteTimeoutException.class)) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }

    /**
     * 检查异常链中是否包含指定类型的异常
     * @param ex 异常对象
     * @param type 要检查的异常类型
     * @return boolean 是否包含指定类型的异常
     */
    private boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        Throwable cur = ex;
        int depth = 0;
        while (cur != null && depth++ < 12) {
            if (type.isInstance(cur)) return true;
            cur = cur.getCause();
        }
        return false;
    }

}
