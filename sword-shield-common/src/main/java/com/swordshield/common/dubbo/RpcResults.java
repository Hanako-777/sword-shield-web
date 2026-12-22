package com.swordshield.common.dubbo;

import com.swordshield.api.common.RpcResult;
import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;

/**
 * Dubbo RPC 消费方拆箱工具，将远端 {@link RpcResult} 中的业务失败还原为本地 {@link BusinessException}。
 */
public final class RpcResults {
    private RpcResults() {}

    /**
     * 校验无返回值或仅关心是否成功的 RPC 调用结果，失败时在本地抛出 BusinessException。
     *
     * @param result 远端返回的 RpcResult
     */
    public static void checkError(RpcResult<?> result) {
        if (result == null) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE);
        }
        if (!result.isSuccess()) {
            throw new BusinessException(ErrorCode.fromCode(result.getCode()), result.getMessage());
        }
    }

    /**
     * 校验并拆箱获取业务数据，失败时在本地抛出 BusinessException（触发本地事务回滚与 HTTP 转换）。
     *
     * @param result 远端返回的 RpcResult
     * @param <T>    业务数据类型
     * @return 成功时的业务数据
     */
    public static <T> T unwrap(RpcResult<T> result) {
        checkError(result);
        return result.getData();
    }
}
