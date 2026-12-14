package com.swordshield.common;

/** 将可公开的失败原因交给 HTTP 层，避免按异常文案匹配。 */
public final class BusinessException extends RuntimeException {
    public final ErrorCode error;

    public BusinessException(ErrorCode error) {
        super(error.message);
        this.error = error;
    }
}
