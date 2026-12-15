package com.swordshield.common;

import com.alibaba.csp.sentinel.slots.block.BlockException;
import jakarta.validation.ConstraintViolationException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 公共 MVC 全局异常处理器。
 *
 * <p>负责将业务异常、参数校验错误及框架异常统一转换为 RFC 7807 {@link ProblemDetail}。
 */
@RestControllerAdvice
// 保持最低优先级，确保各微服务声明的专属异常处理器（例如 Identity 存储依赖故障）能够优先匹配。
@Order(Ordered.LOWEST_PRECEDENCE)
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 归类为必填缺失的 Bean Validation 约束名集合。 */
    private static final Set<String> REQUIRED_CONSTRAINT_CODES = Set.of("NotNull", "NotBlank", "NotEmpty");

    /**
     * 处理业务层显式抛出的公开业务异常。
     *
     * @param exception 业务异常
     * @return 带错误码与可公开业务提示的 ProblemDetail
     */
    @ExceptionHandler
    public ProblemDetail business(BusinessException exception) {
        // 1. 按枚举构造对应 HTTP 状态与错误码的问题详情。
        ProblemDetail problem = exception.error.problem();

        // 2. 使用业务异常携带的公开提示覆盖默认文案。
        problem.setDetail(exception.getMessage());
        return problem;
    }

    /**
     * 处理请求体与表单参数绑定/校验失败异常。
     *
     * @param exception 绑定或校验异常
     * @return 带字段错误列表的 ProblemDetail
     */
    @ExceptionHandler
    public ProblemDetail validation(BindException exception) {
        // 1. 构造统一的校验失败问题详情。
        ProblemDetail problem = ErrorCode.VALIDATION_FAILED.problem();

        // 2. 仅提取字段名、错误分类与安全提示，不回显被拒绝的原始输入。
        problem.setProperty("errors", exception.getFieldErrors().stream()
                .map(FieldIssue::from)
                .toList());
        return problem;
    }

    /**
     * 对外公开的单个字段校验错误项。
     *
     * @param field  字段名
     * @param code   错误分类（REQUIRED 或 INVALID）
     * @param detail 面向调用方的安全提示
     */
    public record FieldIssue(String field, String code, String detail) {
        /**
         * 将 Spring {@link FieldError} 转换为公开字段错误项。
         *
         * @param field Spring 字段错误对象
         * @return 规范化后的字段错误项
         */
        static FieldIssue from(FieldError field) {
            // 1. 绑定失败归为格式非法；否则按必填注解集合区分 REQUIRED 与 INVALID。
            boolean required = !field.isBindingFailure() && REQUIRED_CONSTRAINT_CODES.contains(field.getCode());
            String code = required ? "REQUIRED" : "INVALID";

            // 2. 生成非空的安全错误描述。
            String detail = resolveDetail(field, required);
            return new FieldIssue(field.getField(), code, detail);
        }

        // 绑定失败时框架原文可能包含原始输入值和 Java 类型名，且部分校验注解可能未配置默认提示，因此统一收敛为安全非空文案。
        private static String resolveDetail(FieldError field, boolean required) {
            if (field.isBindingFailure()) {
                return "字段格式错误";
            }
            String message = field.getDefaultMessage();
            if (message != null && !message.isBlank()) {
                return message;
            }
            return required ? "该字段不能为空" : "字段格式错误";
        }
    }

    /**
     * 兜底处理框架异常、已有权限/限流异常以及未知内部异常。
     *
     * @param exception 未被更具体处理器捕获的异常
     * @return 符合公开契约的 ProblemDetail
     */
    @ExceptionHandler
    public ProblemDetail handle(Exception exception) {
        // 1. 保留框架已确定的 HTTP 状态，例如方法不支持、媒体类型不支持、缺少必要参数等。
        if (exception instanceof ErrorResponse error) {
            return ErrorCode.httpProblem(error.getStatusCode().value());
        }
        if (exception instanceof HttpMessageNotReadableException
                || exception instanceof TypeMismatchException) {
            return ErrorCode.BAD_REQUEST.problem();
        }

        // 2. 转换已有明确业务语义的校验、权限、认证、限流与远程调用异常。
        if (exception instanceof ConstraintViolationException) return ErrorCode.VALIDATION_FAILED.problem();
        if (exception instanceof ForbiddenException forbidden) return forbidden.error.problem();
        if (exception instanceof SecurityException) return ErrorCode.UNAUTHORIZED.problem();
        if (exception instanceof BlockException || exception instanceof TooManyRequestsException) {
            return ErrorCode.TOO_MANY_REQUESTS.problem();
        }
        if (exception instanceof RemoteServiceException remote) return ErrorCode.httpProblem(remote.getCode());

        // 3. 未识别的内部异常（包括未显式声明为业务错误的 IllegalArgumentException）仅记服务端日志，对外返回通用 500。
        // 内部程序或第三方库抛出的异常原文可能暴露实现细节，不能直接展示给客户端。
        log.error("请求处理失败", exception);
        return ErrorCode.INTERNAL_ERROR.problem();
    }
}
