package org.dromara.gateway.handler;

import cn.dev33.satoken.exception.NotLoginException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.HttpStatus;
import org.dromara.common.core.domain.R;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.satoken.handler.SaTokenExceptionHandler;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 网关统一异常处理
 *
 * @author Lion Li
 */
@Slf4j
@RestControllerAdvice
public class GatewayExceptionHandler {

    @ExceptionHandler(NotLoginException.class)
    public void handleNotLogin(HttpServletRequest request, HttpServletResponse response, NotLoginException ex) throws IOException {
        log.warn("[网关认证失败]请求路径:{},异常信息:{}", request.getRequestURI(), ex.getMessage());
        // 只给通用提示，不回显 Sa-Token 的原始报错（里面带令牌值和框架信息）
        writeJson(response, HttpStatus.UNAUTHORIZED, SaTokenExceptionHandler.notLoginMessage(ex));
    }

    @ExceptionHandler(Throwable.class)
    public void handle(HttpServletRequest request, HttpServletResponse response, Throwable ex) throws IOException {
        int code;
        String msg;
        String exceptionMessage = ex.getMessage();
        if ("NotFoundException".equals(ex.getClass().getSimpleName())
            || (exceptionMessage != null && exceptionMessage.contains("Unable to find instance"))) {
            code = HttpStatus.NOT_FOUND;
            msg = "服务未找到";
        } else if (ex instanceof ResponseStatusException responseStatusException) {
            code = responseStatusException.getStatusCode().value();
            // 不回显 Spring 的原始报错（如 404 NOT_FOUND "No static resource ..."，会暴露框架和内部路径）
            msg = statusMessage(code);
        } else {
            code = HttpStatus.ERROR;
            msg = "内部服务器错误";
        }

        log.error("[网关异常处理]请求路径:{},异常信息:{}", request.getRequestURI(), exceptionMessage, ex);
        writeJson(response, code, msg);
    }

    /**
     * 按状态码给通用提示。
     *
     * @param code HTTP 状态码
     * @return 对外提示
     */
    private static String statusMessage(int code) {
        if (code == HttpStatus.NOT_FOUND) {
            return "请求地址不存在";
        }
        if (code == HttpStatus.BAD_METHOD) {
            return "请求方式不支持";
        }
        if (code >= HttpStatus.ERROR) {
            return "内部服务器错误";
        }
        return "请求错误";
    }

    private void writeJson(HttpServletResponse response, int code, String msg) throws IOException {
        response.setStatus(code);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(JsonUtils.toJsonString(R.fail(code, msg)));
    }
}
