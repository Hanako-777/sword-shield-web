package com.swordshield.common;

/**
 * 可直接对外公开的业务异常。
 */
public final class BusinessException extends RuntimeException {
    /** 关联的公开错误码枚举，同时决定 HTTP 状态码与默认提示。 */
    public final ErrorCode error;

    public BusinessException(ErrorCode error) {
        this(error, error.message, null);
    }

    public BusinessException(ErrorCode error, Throwable cause) {
        this(error, error.message, cause);
    }

    public BusinessException(ErrorCode error, String detail) {
        this(error, detail, null);
    }

    public BusinessException(ErrorCode error, String detail, Throwable cause) {
        super(resolveDetail(error, detail), cause);
        this.error = error;
    }

    private static String resolveDetail(ErrorCode error, String detail) {
        return detail == null || detail.isBlank() ? error.message : detail;
    }
}
