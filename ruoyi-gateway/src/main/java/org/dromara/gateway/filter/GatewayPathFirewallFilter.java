package org.dromara.gateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.PathFirewallUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.gateway.config.properties.FirewallProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 网关请求路径防火墙，排在所有过滤器（包括 Sa-Token 鉴权和路由转发）之前。
 * <p>
 * 本项目的网关是 Spring Cloud Gateway Server MVC（Servlet），所以这里和服务侧一样是 Servlet 过滤器，规则共用
 * {@link PathFirewallUtils}。做两件事：
 * <ol>
 *     <li>拒绝 {@code ;}、编码的 {@code . / \}、二次编码、{@code //}、{@code ..} 这类网关和下游理解不一致、
 *     可用来绕过路径规则的写法（400）。</li>
 *     <li>拦截经网关访问 actuator 的请求（404）：网关按 {@code /system/**} 这类前缀转发并去掉第一段，
 *     {@code /system/actuator/env} 到了下游就是 {@code /actuator/env}；下游的 actuator 只有一个 Basic Auth，
 *     账号是公开的模板默认值时等于没有。下游的 actuator 一律不经网关对外，网关自己的端点只放行
 *     {@link FirewallProperties#getActuatorWhitelist()} 里的路径（默认只有健康检查）。</li>
 * </ol>
 * 关闭：{@code security.firewall.enabled=false}（不建议）。
 *
 * @author security-hardening
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(value = "security.firewall.enabled", havingValue = "true", matchIfMissing = true)
public class GatewayPathFirewallFilter extends OncePerRequestFilter {

    private final FirewallProperties properties;

    public GatewayPathFirewallFilter(FirewallProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (uri != null) {
            if (PathFirewallUtils.isBlocked(uri)) {
                log.warn("拦截可疑请求路径 {} {}", request.getMethod(), uri);
                reject(response, HttpServletResponse.SC_BAD_REQUEST, "非法请求");
                return;
            }
            if (PathFirewallUtils.hasActuatorSegment(uri) && !isWhitelisted(request, uri)) {
                log.warn("拦截经网关访问 actuator 的请求 {} {}", request.getMethod(), uri);
                reject(response, HttpServletResponse.SC_NOT_FOUND, "请求地址不存在");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    /**
     * 判断是否是放行的网关自身 actuator 路径。
     *
     * @param request 当前请求
     * @param uri     原始请求路径
     * @return true 表示放行
     */
    private boolean isWhitelisted(HttpServletRequest request, String uri) {
        String contextPath = request.getContextPath();
        String path = StringUtils.isNotEmpty(contextPath) && uri.startsWith(contextPath)
            ? uri.substring(contextPath.length()) : uri;
        return StringUtils.matches(path, properties.getActuatorWhitelist());
    }

    /**
     * 直接写出错误响应，不进入后续过滤器和路由。
     *
     * @param response 响应
     * @param code     HTTP 状态码
     * @param msg      提示
     * @throws IOException 写出失败
     */
    private static void reject(HttpServletResponse response, int code, String msg) throws IOException {
        response.setStatus(code);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":" + code + ",\"msg\":\"" + msg + "\",\"data\":null}");
    }

}
