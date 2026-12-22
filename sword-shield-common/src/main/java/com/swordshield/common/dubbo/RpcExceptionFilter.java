package com.swordshield.common.dubbo;

import com.swordshield.api.common.RpcResult;
import com.swordshield.common.BusinessException;
import java.lang.reflect.Method;
import org.apache.dubbo.rpc.Filter;
import org.apache.dubbo.rpc.Invocation;
import org.apache.dubbo.rpc.Invoker;
import org.apache.dubbo.rpc.Result;
import org.apache.dubbo.rpc.RpcException;
import org.apache.dubbo.rpc.service.GenericService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dubbo Provider 侧业务异常收口过滤器。
 *
 * <p>当返回类型为 {@link RpcResult} 的 Dubbo 方法抛出 {@link BusinessException} 时，
 * 自动转换为 {@link RpcResult#fail} 返回，避免被 Dubbo 默认 ExceptionFilter 包装成普通 RuntimeException
 * 并跨网络序列化异常堆栈；未知系统异常不拦截，保持原有异常传播并记录完整堆栈。
 */
public class RpcExceptionFilter implements Filter, Filter.Listener {
    private static final Logger log = LoggerFactory.getLogger(RpcExceptionFilter.class);

    @Override
    public Result invoke(Invoker<?> invoker, Invocation invocation) throws RpcException {
        return invoker.invoke(invocation);
    }

    @Override
    public void onResponse(Result appResponse, Invoker<?> invoker, Invocation invocation) {
        if (!appResponse.hasException() || GenericService.class == invoker.getInterface()) {
            return;
        }

        // 1. 仅拦截声明返回 RpcResult 的接口方法，避免干扰返回普通对象的旧接口。
        if (!returnsRpcResult(invoker.getInterface(), invocation)) {
            return;
        }

        // 2. 业务异常转为 RpcResult.fail 返回；未知系统异常记录完整堆栈并继续按异常抛出。
        Throwable ex = appResponse.getException();
        if (ex instanceof BusinessException biz) {
            log.info("Dubbo 业务失败 method={}.{} code={}",
                    invoker.getInterface().getSimpleName(), invocation.getMethodName(), biz.error.name());
            appResponse.setException(null);
            appResponse.setValue(RpcResult.fail(biz.error.name(), biz.getMessage()));
            return;
        }

        log.error("Dubbo 系统异常 method={}.{}",
                invoker.getInterface().getSimpleName(), invocation.getMethodName(), ex);
    }

    @Override
    public void onError(Throwable t, Invoker<?> invoker, Invocation invocation) {
        log.error("Dubbo 调用异常 method={}.{}",
                invoker.getInterface().getSimpleName(), invocation.getMethodName(), t);
    }

    private static boolean returnsRpcResult(Class<?> serviceInterface, Invocation invocation) {
        try {
            Method method = serviceInterface.getMethod(invocation.getMethodName(), invocation.getParameterTypes());
            return RpcResult.class.isAssignableFrom(method.getReturnType());
        } catch (NoSuchMethodException ignored) {
            return false;
        }
    }
}
