package com.swordshield.common;

import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 公共 Spring MVC 全局异常处理器。
 *
 * <p>负责将业务异常、参数校验失败、请求格式错误及未预期异常统一转换为 {@link ApiErrorResponse}。
 */
@RestControllerAdvice
// 仅在 Servlet 业务服务生效，避免依赖 common 模块的 WebFlux 网关误加载 MVC 异常处理器。
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
// 保持最低优先级，确保各微服务声明的专属异常处理器（如 Identity 存储依赖故障）能够优先匹配。
@Order(Ordered.LOWEST_PRECEDENCE)
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 处理业务层显式抛出的业务异常。
     *
     * @param e 业务异常
     * @return 对应 HTTP 状态码与错误体
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusiness(BusinessException e) {
        // 1. 按状态码分级记日志：5xx 打完整堆栈，403/429 记 warn，普通业务失败记简短 info。
        int status = e.error.status.value();
        if (status >= 500) {
            log.error("业务异常 status={} code={}", status, e.error.name(), e);
        } else if (status == 403 || status == 429) {
            log.warn("请求被拒绝 status={} code={}", status, e.error.name());
        } else {
            log.info("业务失败 status={} code={}", status, e.error.name());
        }

        // 2. 返回对应 HTTP 状态与安全业务提示。
        return ResponseEntity.status(e.error.status)
                .body(ApiErrorResponse.of(e.error, e.getMessage()));
    }

    /**
     * 处理请求体或表单参数校验/绑定失败异常（同时覆盖子类 MethodArgumentNotValidException）。
     *
     * @param e 校验或绑定异常
     * @return 400 VALIDATION_FAILED 响应（顶层放第一条提示，errors 放扁平字段映射）
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(BindException e) {
        // 1. 收集字段错误，同一字段保留第一条提示。
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError fieldError : e.getFieldErrors()) {
            // 绑定失败时框架原文可能包含用户原始输入与 Java 类型名，收敛为固定安全文案。
            String msg = fieldError.isBindingFailure() ? "字段格式错误" : fieldError.getDefaultMessage();
            errors.putIfAbsent(fieldError.getField(), (msg == null || msg.isBlank()) ? "字段格式错误" : msg);
        }

        // 2. 顶层 message 放第一条错误，方便简单页面直接弹 Toast，同时记录不含输入值的字段名日志。
        String firstMessage = errors.isEmpty() ? ErrorCode.VALIDATION_FAILED.message : errors.values().iterator().next();
        log.info("参数校验失败 status=400 fields={}", errors.keySet());
        return ResponseEntity.badRequest().body(ApiErrorResponse.validation(firstMessage, errors));
    }

    /**
     * 处理不可读 JSON 与请求参数类型转换失败异常。
     *
     * @param e 格式或类型转换异常
     * @return 400 BAD_REQUEST 响应
     */
    @ExceptionHandler({HttpMessageNotReadableException.class, TypeMismatchException.class})
    public ResponseEntity<ApiErrorResponse> handleBadRequest(Exception e) {
        // 1. 仅记录简短类型名，不把 Jackson 底层报错或原始输入透传给前端。
        log.info("请求格式错误 status=400 exception={}", e.getClass().getSimpleName());
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.of(ErrorCode.BAD_REQUEST, ErrorCode.BAD_REQUEST.message));
    }

    /**
     * 兜底处理 Spring MVC 内置框架异常及未预期系统异常。
     *
     * @param e 未被上方处理器捕获的异常
     * @return 保留框架状态的响应，或脱敏后的 500 响应
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnknown(Exception e) {
        // 1. 识别 Spring MVC 内置框架异常（404/405/413/415/缺必填参数等），保留原有状态码与响应头。
        // 避免写 Exception 兜底后把客户端 4xx 误吞为 500 并触发误告警。
        if (e instanceof ErrorResponse error) {
            int status = error.getStatusCode().value();
            ErrorCode code = ErrorCode.fromHttpStatus(status);
            if (status >= 500) {
                log.error("框架请求失败 status={}", status, e);
            } else {
                log.info("框架请求未通过 status={} code={}", status, code.name());
            }
            return ResponseEntity.status(status)
                    .headers(error.getHeaders())
                    .body(ApiErrorResponse.of(code, code.message));
        }

        // 2. 未预期系统异常必打完整堆栈日志，对外强制脱敏返回通用 500。
        log.error("未知系统异常 status=500", e);
        return ResponseEntity.internalServerError()
                .body(ApiErrorResponse.of(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.message));
    }
}
