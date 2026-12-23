package com.swordshield.common;

import jakarta.servlet.RequestDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.DefaultErrorAttributes;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

import java.util.Map;

/** 让 Spring Boot 默认 /error 出口也使用统一 JSON 错误字段。 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ServletApiErrorAttributes extends DefaultErrorAttributes {
    private static final Logger log = LoggerFactory.getLogger(ServletApiErrorAttributes.class);

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest request, ErrorAttributeOptions options) {
        // 1. 使用 Servlet 容器确定的状态码和原始请求追踪号。
        Object errorStatus = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE, RequestAttributes.SCOPE_REQUEST);
        int status = errorStatus instanceof Integer value ? value : 500;
        ErrorCode code = ErrorCode.fromHttpStatus(status);
        Object requestTrace = request.getAttribute(TraceUtils.TRACE_ID_HEADER, RequestAttributes.SCOPE_REQUEST);
        String traceId = requestTrace instanceof String value ? value : TraceUtils.currentTraceId().orElse("");

        // 2. 对容器层未处理的系统异常补充带追踪号的原始堆栈日志。
        // Tomcat 外层日志发生在 TraceIdFilter 已清理 MDC 之后，无法稳定关联原始请求。
        if (status >= 500) {
            Throwable error = getError(request);
            try (var ignored = MDC.putCloseable(TraceUtils.TRACE_ID_MDC_KEY, traceId)) {
                log.error("Servlet 请求失败 status={}", status, error);
            }
        }

        // 3. 复用通用错误码和安全提示，不暴露容器的异常原文。
        return Map.of("code", code.name(), "message", code.message, "traceId", traceId);
    }
}
