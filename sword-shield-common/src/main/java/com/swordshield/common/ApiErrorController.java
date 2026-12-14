package com.swordshield.common;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ProblemDetail;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API错误控制器，用于处理系统错误并返回统一格式的错误响应
 */
@RestController
public class ApiErrorController implements ErrorController {

    /** 容器转发到 /error 时沿用原始 HTTP 状态，不暴露容器异常。 */
    @RequestMapping("${server.error.path:${error.path:/error}}")
    public ProblemDetail error(HttpServletRequest request) {
        Object status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        return ErrorCode.httpProblem(status instanceof Integer value ? value : 500);
    }
}
