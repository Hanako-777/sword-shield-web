package com.swordshield.common;

import org.springframework.http.HttpStatus;

/**
 * 公开错误码枚举（枚举名是公开契约，提示文字可以独立修改）。
 *
 * <p>准入铁律：只用于弹窗提示的失败一律复用通用大类码（BAD_REQUEST / CONFLICT / UNPROCESSABLE_ENTITY），
 * 仅当调用方需要按 code 写 if 分支或单独监控时才新增专属枚举。
 */
public enum ErrorCode {
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "请求参数错误"),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "请检查提交的字段"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "用户名或密码错误"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "请先登录"),
    ACCESS_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "访问令牌已过期"),
    ACCESS_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "访问令牌无效"),
    REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "刷新凭证无效或已过期"),
    REFRESH_TOKEN_REUSED(HttpStatus.UNAUTHORIZED, "刷新凭证已被使用"),
    ADMIN_SESSION_INVALID(HttpStatus.UNAUTHORIZED, "管理员会话已失效"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "拒绝访问"),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN, "账号已被禁用"),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "CSRF校验失败"),
    ORIGIN_NOT_ALLOWED(HttpStatus.FORBIDDEN, "请求来源不可信"),
    PERMISSION_DENIED(HttpStatus.FORBIDDEN, "权限不足"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "资源不存在"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "请求方法不支持"),
    USERNAME_EXISTS(HttpStatus.CONFLICT, "用户名已存在"),
    ALREADY_REGISTERED(HttpStatus.CONFLICT, "您已报名该活动，无需重复报名"),
    CONFLICT(HttpStatus.CONFLICT, "资源状态冲突"),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "请求内容过大"),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请求内容类型不支持"),
    UNPROCESSABLE_ENTITY(HttpStatus.UNPROCESSABLE_ENTITY, "当前状态无法执行该操作"),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后重试"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "服务器内部错误"),
    BAD_GATEWAY(HttpStatus.BAD_GATEWAY, "上游服务响应异常"),
    AUTH_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "认证服务暂不可用"),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "服务暂不可用"),
    GATEWAY_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "上游服务响应超时");

    public final HttpStatus status;
    public final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    /**
     * 将字符串错误码还原为枚举（供 Dubbo RPC 消费方还原业务异常使用）。
     *
     * @param code 字符串错误码
     * @return 匹配的枚举，未识别时回退为 INTERNAL_ERROR
     */
    public static ErrorCode fromCode(String code) {
        if (code == null || code.isBlank()) {
            return INTERNAL_ERROR;
        }
        try {
            return ErrorCode.valueOf(code);
        } catch (IllegalArgumentException ignored) {
            return INTERNAL_ERROR;
        }
    }

    /**
     * 将标准 HTTP 状态码映射到对应的通用大类错误码。
     *
     * @param status HTTP 状态码
     * @return 对应的通用大类 ErrorCode
     */
    public static ErrorCode fromHttpStatus(int status) {
        return switch (status) {
            case 400 -> BAD_REQUEST;
            case 401 -> UNAUTHORIZED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 409 -> CONFLICT;
            case 413 -> PAYLOAD_TOO_LARGE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 422 -> UNPROCESSABLE_ENTITY;
            case 429 -> TOO_MANY_REQUESTS;
            case 500 -> INTERNAL_ERROR;
            case 502 -> BAD_GATEWAY;
            case 503 -> SERVICE_UNAVAILABLE;
            case 504 -> GATEWAY_TIMEOUT;
            default -> status >= 500 ? INTERNAL_ERROR : BAD_REQUEST;
        };
    }
}
