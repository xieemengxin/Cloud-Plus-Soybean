package org.dromara.common.web.filter;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.PathFirewallUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 请求路径防火墙（服务侧）。
 * <p>
 * 网关、鉴权过滤器按字符串前缀匹配路径，而 Servlet 容器和 Spring MVC 会再做一次规范化（去掉分号参数、解码、合并斜杠、
 * 解析 ./..），两边看到的路径不一样就能绕过：比如 {@code /actuator;/env}、{@code /api/%2e%2e/actuator/env}、
 * {@code //actuator/env}。这里在最前面直接拒绝这类「需要规范化才能读懂」的路径，只检查路径部分，不管查询参数。
 * <p>
 * 微服务版里网关已经有同样的检查（{@code GatewayPathFirewallFilter}），服务侧再查一遍，防止绕过网关直连服务端口。
 * 判定规则见 {@link PathFirewallUtils}。
 *
 * @author security-hardening
 */
@Slf4j
public class PathFirewallFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
        throws IOException, ServletException {
        if (request instanceof HttpServletRequest req && response instanceof HttpServletResponse resp) {
            String uri = req.getRequestURI();
            if (uri != null && isBlocked(uri)) {
                log.warn("拦截可疑请求路径 {} {}", req.getMethod(), uri);
                resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
                resp.setContentType("application/json;charset=UTF-8");
                resp.getWriter().write("{\"code\":400,\"msg\":\"非法请求\",\"data\":null}");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    /**
     * 判断原始路径是否需要拒绝。
     *
     * @param rawUri 未解码的请求路径（不含查询参数）
     * @return true 表示拒绝
     */
    public static boolean isBlocked(String rawUri) {
        return PathFirewallUtils.isBlocked(rawUri);
    }

}
