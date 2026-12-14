package com.swordshield.gateway;

import com.swordshield.common.TraceUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.server.WebFilter;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 全局链路追踪过滤器
 * 负责在网关层面处理请求的链路追踪，包括生成traceId、记录请求日志、设置响应头等
 */
@Component
// 在 Spring Security 拒绝请求之前注册响应回调，覆盖未匹配路由的请求。
@Order(-101)
public class TraceWebFilter implements WebFilter {
    private static final Logger log = LoggerFactory.getLogger(TraceWebFilter.class);


    private final GatewayTraceContext traceContext;

    /**
     * 构造函数
     * @param traceContext 链路追踪上下文
     */
    public TraceWebFilter(GatewayTraceContext traceContext) {
        this.traceContext = traceContext;
    }

    /**
     * 过滤器主方法，处理请求的链路追踪逻辑
     * @param exchange 服务器Web交换对象
     * @param chain 过滤器链
     * @return Mono<Void> 异步处理结果
     */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        long startNanos = System.nanoTime();
        String method = exchange.getRequest().getMethod() == null ? "?" : exchange.getRequest().getMethod().name();
        String path = exchange.getRequest().getURI().getRawPath();

        // 1. 一次请求只使用同一个追踪上下文，异步结束时线程可能已经切换。
        GatewayTraceContext.TraceInfo trace = traceContext.ensureTraceInfo(exchange);
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(TraceUtils.TRACE_ID_HEADER, trace.traceId());
            return Mono.empty();
        });

        // 2. 无论路由转发还是安全链拒绝，都在结束时记录同一 ID。
        return chain.filter(exchange)
                .doFinally(signalType -> logAccess(exchange, startNanos, method, path, trace));
    }

    /**
     * 记录访问日志
     * 在请求处理完成后记录请求方法、路径、状态码和处理时长
     * @param exchange 服务器Web交换对象
     * @param startNanos 请求开始时间（纳秒）
     * @param method HTTP请求方法
     * @param path 请求路径
     * @param traceInfo 进入安全链之前取得的追踪信息
     */
    private void logAccess(ServerWebExchange exchange, long startNanos, String method, String path,
                           GatewayTraceContext.TraceInfo traceInfo) {
        // 设置MDC上下文，用于日志输出中的traceId
        MDC.put(TraceUtils.TRACE_ID_MDC_KEY, traceInfo.traceId());
        MDC.put(TraceUtils.OTEL_TRACE_ID_MDC_KEY, traceInfo.traceId());
        try {
            int status = exchange.getResponse().getStatusCode() == null ? 0 : exchange.getResponse().getStatusCode().value();
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.info("GW {} {} -> {} ({} ms)", method, path, status, durationMs);
        } finally {
            // 清理MDC上下文，避免影响后续请求
            MDC.remove(TraceUtils.TRACE_ID_MDC_KEY);
            MDC.remove(TraceUtils.OTEL_TRACE_ID_MDC_KEY);
        }
    }
}
