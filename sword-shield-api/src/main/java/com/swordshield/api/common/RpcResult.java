package com.swordshield.api.common;

import java.io.Serializable;

/**
 * 内部 Dubbo RPC 统一返回包装（仅用于 Java 服务间 RPC 通信，不直接暴露给对外 HTTP 接口）。
 *
 * @param <T> 业务数据类型
 */
public class RpcResult<T> implements Serializable {
    private static final long serialVersionUID = 1L;

    /** 成功结果码。 */
    public static final String SUCCESS_CODE = "SUCCESS";

    /** 结果码：成功为 SUCCESS，业务失败为对应的 ErrorCode 名称。 */
    private String code;

    /** 面向调用方的错误提示（成功时为 null）。 */
    private String message;

    /** 成功时携带的业务数据（失败时为 null）。 */
    private T data;

    public RpcResult() {}

    public RpcResult(String code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    /**
     * 构造带数据的成功结果。
     */
    public static <T> RpcResult<T> ok(T data) {
        return new RpcResult<>(SUCCESS_CODE, null, data);
    }

    /**
     * 构造无数据的成功结果。
     */
    public static RpcResult<Void> ok() {
        return new RpcResult<>(SUCCESS_CODE, null, null);
    }

    /**
     * 构造业务失败结果。
     */
    public static <T> RpcResult<T> fail(String code, String message) {
        return new RpcResult<>(code, message, null);
    }

    /**
     * 判断本次 RPC 调用是否业务成功。
     */
    public boolean isSuccess() {
        return SUCCESS_CODE.equals(code);
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }
}
