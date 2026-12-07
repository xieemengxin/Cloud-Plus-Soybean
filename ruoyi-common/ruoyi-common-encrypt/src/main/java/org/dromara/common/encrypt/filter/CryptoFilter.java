package org.dromara.common.encrypt.filter;

import cn.hutool.core.util.ObjectUtil;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.constant.HttpStatus;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.encrypt.annotation.ApiEncrypt;
import org.dromara.common.encrypt.properties.ApiDecryptProperties;
import org.dromara.common.encrypt.utils.ApiCryptoUtils;
import org.springframework.http.HttpMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.IOException;
import java.util.Arrays;


/**
 * Crypto 过滤器
 *
 * @author wdhcr
 */
public class CryptoFilter implements Filter {
    private final ApiDecryptProperties properties;
    private final RequestMappingHandlerMapping requestMappingHandlerMapping;
    private final HandlerExceptionResolver handlerExceptionResolver;

    /**
     * 服务端 X25519 私钥、公钥（32 字节原始值）
     */
    private final byte[] serverPrivateKey;
    private final byte[] serverPublicKey;

    /**
     * 构造加解密过滤器。
     *
     * @param properties                   API 解密配置
     * @param requestMappingHandlerMapping 请求映射处理器
     * @param handlerExceptionResolver     异常处理器
     */
    public CryptoFilter(ApiDecryptProperties properties,
                        RequestMappingHandlerMapping requestMappingHandlerMapping,
                        HandlerExceptionResolver handlerExceptionResolver) {
        this.properties = properties;
        this.requestMappingHandlerMapping = requestMappingHandlerMapping;
        this.handlerExceptionResolver = handlerExceptionResolver;
        this.serverPrivateKey = ApiCryptoUtils.decodeKey(properties.getPrivateKey(), "api-decrypt.privateKey");
        this.serverPublicKey = ApiCryptoUtils.publicKeyOf(serverPrivateKey);
        if (StringUtils.isNotBlank(properties.getPublicKey())
            && !Arrays.equals(serverPublicKey, ApiCryptoUtils.decodeKey(properties.getPublicKey(), "api-decrypt.publicKey"))) {
            throw new IllegalArgumentException("api-decrypt.publicKey 与 privateKey 不是同一对密钥");
        }
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest servletRequest = (HttpServletRequest) request;
        HttpServletResponse servletResponse = (HttpServletResponse) response;
        // 获取加密注解
        ApiEncrypt apiEncrypt = this.getApiEncryptAnnotation(servletRequest);
        boolean responseFlag = apiEncrypt != null && apiEncrypt.response();

        // 请求头里是前端这次请求的临时 X25519 公钥，有它才能派生出本次的会话密钥
        String headerValue = servletRequest.getHeader(properties.getHeaderFlag());
        ApiCryptoUtils.SessionKeys keys = null;
        if (StringUtils.isNotBlank(headerValue)) {
            try {
                keys = ApiCryptoUtils.deriveSessionKeys(serverPrivateKey, serverPublicKey,
                    ApiCryptoUtils.decodeKey(headerValue, "加密请求头"));
            } catch (IllegalArgumentException e) {
                reject(servletRequest, servletResponse, HttpStatus.BAD_REQUEST, "请求数据无效");
                return;
            }
        }

        ServletRequest requestWrapper = null;
        EncryptResponseBodyWrapper responseBodyWrapper = null;
        // 是否为 put 或者 post 请求
        if (HttpMethod.PUT.matches(servletRequest.getMethod()) || HttpMethod.POST.matches(servletRequest.getMethod())) {
            if (keys != null) {
                // 请求解密，密文被改动或密钥不对都会失败
                try {
                    requestWrapper = new DecryptRequestBodyWrapper(servletRequest, keys.requestKey());
                } catch (IllegalArgumentException e) {
                    reject(servletRequest, servletResponse, HttpStatus.BAD_REQUEST, "请求数据无效");
                    return;
                }
            } else if (ObjectUtil.isNotNull(apiEncrypt)) {
                // 要求加密的接口没带加密头
                reject(servletRequest, servletResponse, HttpStatus.FORBIDDEN, "没有访问权限，请联系管理员授权");
                return;
            }
        }
        // 响应加密要用前端这次的临时公钥派生的密钥，没带加密头就没法加密
        if (responseFlag) {
            if (keys == null) {
                reject(servletRequest, servletResponse, HttpStatus.FORBIDDEN, "没有访问权限，请联系管理员授权");
                return;
            }
            responseBodyWrapper = new EncryptResponseBodyWrapper(servletResponse);
        }

        chain.doFilter(
            ObjectUtil.defaultIfNull(requestWrapper, request),
            ObjectUtil.defaultIfNull(responseBodyWrapper, response));

        if (responseFlag) {
            // 对原始内容加密后写出
            String encryptContent = responseBodyWrapper.getEncryptContent(
                servletResponse, keys.responseKey(), properties.getHeaderFlag());
            servletResponse.getWriter().write(encryptContent);
        }
    }

    /**
     * 交给统一异常处理返回错误，不暴露解密细节。
     */
    private void reject(HttpServletRequest request, HttpServletResponse response, int code, String message) {
        handlerExceptionResolver.resolveException(request, response, null, new ServiceException(message, code));
    }

    /**
     * 获取 ApiEncrypt 注解
     *
     * @param servletRequest 当前请求
     * @return API 加密注解
     */
    private ApiEncrypt getApiEncryptAnnotation(HttpServletRequest servletRequest) {
        // 获取注解
        try {
            HandlerExecutionChain mappingHandler = requestMappingHandlerMapping.getHandler(servletRequest);
            if (ObjectUtil.isNotNull(mappingHandler)) {
                Object handler = mappingHandler.getHandler();
                if (ObjectUtil.isNotNull(handler)) {
                    // 从handler获取注解
                    if (handler instanceof HandlerMethod handlerMethod) {
                        return handlerMethod.getMethodAnnotation(ApiEncrypt.class);
                    }
                }
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /**
     * 销毁过滤器。
     */
    @Override
    public void destroy() {
    }
}
