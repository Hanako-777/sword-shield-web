package com.swordshield.gateway.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.swordshield.common.ApiErrorResponse;
import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import com.swordshield.common.TraceUtils;
import com.swordshield.gateway.GatewayTraceContext;
import java.util.concurrent.TimeoutException;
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

/**
 * 网关 WebFlux 全局异常处理器，同时供网关安全链复用，统一输出 {@link ApiErrorResponse}。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayErrorWebExceptionHandler implements WebExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);

    private final ObjectMapper objectMapper;
    private final GatewayTraceContext traceContext;

    public GatewayErrorWebExceptionHandler(ObjectMapper objectMapper, GatewayTraceContext traceContext) {
        this.objectMapper = objectMapper;
        this.traceContext = traceContext;
    }

    /**
     * 拦截网关转发及过滤器链抛出的异常，统一转为标准错误 JSON。
     *
     * @param exchange 当前网关请求上下文
     * @param ex       抛出的异常
     * @return 异步写出完成信号
     */
    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        // 1. 业务异常保留自身状态与提示；其余异常映射为标准 HTTP 状态与通用大类码。
        if (ex instanceof BusinessException e) {
            return writeError(exchange, e.error.status.value(), e.error, e.getMessage(), e);
        }
        int status = resolveStatus(ex);
        ErrorCode error = ErrorCode.fromHttpStatus(status);
        return writeError(exchange, status, error, error.message, ex);
    }

    /**
     * 供网关安全链在 401/403 拒绝时复用，统一输出 ApiErrorResponse。
     *
     * @param exchange 当前网关请求上下文
     * @param error    拒绝原因对应的错误码
     * @return 异步写出完成信号
     */
    Mono<Void> writeError(ServerWebExchange exchange, ErrorCode error) {
        return writeError(exchange, error, error.message);
    }

    /** 内部认证已返回安全业务提示时，保留具体拒绝原因。 */
    Mono<Void> writeError(ServerWebExchange exchange, ErrorCode error, String message) {
        return writeError(exchange, error.status.value(), error, message, null);
    }

    private Mono<Void> writeError(ServerWebExchange exchange, int status, ErrorCode error, String message, Throwable ex) {
        String traceId = traceContext.ensureTraceInfo(exchange).traceId();
        ApiErrorResponse body = ApiErrorResponse.of(error, message, traceId);

        // 1. 分级记日志：5xx 打完整堆栈，403/429 记 warn，其余 4xx 记简短 info。
        String path = exchange.getRequest().getURI().getRawPath();
        MDC.put(TraceUtils.TRACE_ID_MDC_KEY, traceId);
        try {
            if (status >= 500) {
                log.error("GW {} -> {} code={}", path, status, body.code(), ex);
            } else if (status == 403 || status == 429) {
                log.warn("GW {} -> {} code={}", path, status, body.code());
            } else {
                log.info("GW {} -> {} code={}", path, status, body.code());
            }
        } finally {
            // 异步线程复用，记完日志立刻清理 MDC 防止不同请求串号。
            MDC.remove(TraceUtils.TRACE_ID_MDC_KEY);
        }

        // 2. 写出 application/json 响应正文。
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(body);
            exchange.getResponse().setStatusCode(HttpStatus.valueOf(status));
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            exchange.getResponse().getHeaders().setContentLength(bytes.length);
            return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
        } catch (JsonProcessingException e) {
            return Mono.error(e);
        }
    }

    private int resolveStatus(Throwable ex) {
        if (ex instanceof ResponseStatusException rse) {
            return rse.getStatusCode().value();
        }
        if (ex instanceof NotFoundException) {
            return 503;
        }
        if (ex instanceof WebClientRequestException) {
            return 502;
        }
        if (ex instanceof TimeoutException) {
            return 504;
        }
        return 500;
    }
}
