package com.swordshield.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/**
 * 统一的对外 HTTP 极简错误响应体。
 *
 * @param code    稳定的大写下划线错误码
 * @param message 面向调用方展示的安全提示文案
 * @param traceId 当前请求的追踪 ID（无上下文时为空字符串，满足契约必填约束）
 * @param errors  表单校验失败时的扁平字段错误映射（非校验错误为 null 且不序列化）
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiErrorResponse(
        String code,
        String message,
        String traceId,
        Map<String, String> errors
) {
    /**
     * 使用当前线程追踪上下文构造普通错误响应。
     *
     * @param error   错误码枚举
     * @param message 自定义提示文案，为空白时回退为枚举默认提示
     * @return 错误响应对象
     */
    public static ApiErrorResponse of(ErrorCode error, String message) {
        return of(error, message, TraceUtils.currentTraceId().orElse(""));
    }

    /**
     * 使用显式传入的 traceId 构造普通错误响应（供 WebFlux 网关等异步线程使用）。
     *
     * @param error   错误码枚举
     * @param message 自定义提示文案，为空白时回退为枚举默认提示
     * @param traceId 请求追踪 ID
     * @return 错误响应对象
     */
    public static ApiErrorResponse of(ErrorCode error, String message, String traceId) {
        String safeMessage = (message == null || message.isBlank()) ? error.message : message;
        String safeTraceId = traceId == null ? "" : traceId;
        return new ApiErrorResponse(error.name(), safeMessage, safeTraceId, null);
    }

    /**
     * 构造表单参数校验失败响应，携带顶层首条提示与可选字段错误映射。
     *
     * @param message 顶层展示提示（通常为第一条字段错误）
     * @param errors  字段名到错误提示的扁平映射
     * @return 校验失败响应对象
     */
    public static ApiErrorResponse validation(String message, Map<String, String> errors) {
        String safeMessage = (message == null || message.isBlank()) ? ErrorCode.VALIDATION_FAILED.message : message;
        String traceId = TraceUtils.currentTraceId().orElse("");
        Map<String, String> safeErrors = (errors == null || errors.isEmpty()) ? null : errors;
        return new ApiErrorResponse(ErrorCode.VALIDATION_FAILED.name(), safeMessage, traceId, safeErrors);
    }
}
