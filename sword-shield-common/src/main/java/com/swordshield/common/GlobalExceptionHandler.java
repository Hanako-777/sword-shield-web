package com.swordshield.common;

import com.alibaba.csp.sentinel.slots.block.BlockException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 使用业务层选定的错误码，状态由同一个枚举值提供。 */
    @ExceptionHandler
    public ProblemDetail business(BusinessException exception) {
        return exception.error.problem();
    }

    /** 只公开字段名和校验提示，不回显被拒绝的输入。 */
    @ExceptionHandler
    public ProblemDetail validation(BindException exception) {
        ProblemDetail problem = ErrorCode.VALIDATION_FAILED.problem();
        problem.setProperty("errors", exception.getFieldErrors().stream()
                .map(FieldIssue::from)
                .toList());
        return problem;
    }

    public record FieldIssue(String field, String code, String detail) {
        /** 绑定失败时框架的原文可能含请求值和 Java 类型名。 */
        static FieldIssue from(FieldError field) {
            String code = "NotBlank".equals(field.getCode()) ? "REQUIRED" : "INVALID";
            String detail = field.isBindingFailure() ? "字段格式错误" : field.getDefaultMessage();
            return new FieldIssue(field.getField(), code, detail);
        }
    }

    /** 将框架异常和已有服务异常转换成公开契约中的错误。 */
    @ExceptionHandler
    public ProblemDetail handle(Exception exception) {
        // 1. 保留框架已经确定的状态，例如不支持的请求方法和媒体类型。
        if (exception instanceof ErrorResponse error) {
            return ErrorCode.httpProblem(error.getStatusCode().value());
        }
        if (exception instanceof HttpMessageNotReadableException
                || exception instanceof TypeMismatchException) {
            return ErrorCode.BAD_REQUEST.problem();
        }

        // 2. 已知失败使用可公开的描述，未知异常仅写入服务端日志。
        if (exception instanceof IllegalArgumentException invalid) {
            ProblemDetail problem = ErrorCode.BAD_REQUEST.problem();
            // 类型转换错误可能含有原始输入，不能直接展示异常文本。
            if (invalid.getClass() == IllegalArgumentException.class) problem.setDetail(invalid.getMessage());
            return problem;
        }
        if (exception instanceof ConstraintViolationException) return ErrorCode.VALIDATION_FAILED.problem();
        if (exception instanceof ForbiddenException forbidden) return forbidden.error.problem();
        if (exception instanceof SecurityException) return ErrorCode.UNAUTHORIZED.problem();
        if (exception instanceof BlockException || exception instanceof TooManyRequestsException) {
            return ErrorCode.TOO_MANY_REQUESTS.problem();
        }
        if (exception instanceof RemoteServiceException remote) return ErrorCode.httpProblem(remote.getCode());
        log.error("请求处理失败", exception);
        return ErrorCode.INTERNAL_ERROR.problem();
    }
}
