package com.swordshield.common;

/**
 * 可直接对外公开的业务异常。
 *
 * <p>用于表达业务规则拒绝或明确的客户端业务错误，由全局异常处理器转换为
 * {@link org.springframework.http.ProblemDetail}，避免在 HTTP 层依赖异常文案做语义匹配。
 */
public final class BusinessException extends RuntimeException {
    /** 关联的公开错误码枚举，同时决定 HTTP 状态码与默认提示。 */
    public final ErrorCode error;

    /**
     * 使用错误码默认提示构造业务异常。
     *
     * @param error 公开错误码枚举
     */
    public BusinessException(ErrorCode error) {
        this(error, error.message);
    }

    /**
     * 使用指定公开提示构造业务异常。
     *
     * @param error  公开错误码枚举
     * @param detail 面向调用方展示的安全提示；为空白时回退为错误码默认提示
     */
    public BusinessException(ErrorCode error, String detail) {
        super(resolveDetail(error, detail));
        this.error = error;
    }

    // 禁止将 null 或空白文案写入异常消息，保证序列化到 ProblemDetail 时 detail 始终满足契约非空要求。
    private static String resolveDetail(ErrorCode error, String detail) {
        return detail == null || detail.isBlank() ? error.message : detail;
    }
}
