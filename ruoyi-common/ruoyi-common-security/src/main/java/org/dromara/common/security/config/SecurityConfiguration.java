package org.dromara.common.security.config;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.filter.SaServletFilter;
import cn.dev33.satoken.httpauth.basic.SaHttpBasicUtil;
import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.same.SaSameUtil;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.util.SaResult;
import cn.dev33.satoken.util.SaTokenConsts;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.constant.HttpStatus;
import org.dromara.common.core.utils.ServletUtils;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 权限安全配置
 *
 * @author Lion Li
 */
@AutoConfiguration
public class SecurityConfiguration implements WebMvcConfigurer {

    /**
     * 注册sa-token的拦截器
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 注册路由拦截器，自定义验证规则
        registry.addInterceptor(new SaInterceptor()).addPathPatterns("/**");
    }

    /**
     * 校验是否从网关转发
     */
    @Bean
    public SaServletFilter getSaServletFilter() {
        return new SaServletFilter()
            .addInclude("/**")
            .addExclude("/actuator", "/actuator/**")
            .setAuth(obj -> {
                if (SaManager.getConfig().getCheckSameToken()) {
                    SaSameUtil.checkCurrentRequestToken();
                }
                // 对响应体设置默认头 后续代码可以覆盖
                HttpServletResponse response = ServletUtils.getResponse();
                response.setContentType(SaTokenConsts.CONTENT_TYPE_APPLICATION_JSON);
            })
            .setError(e -> SaResult.error("认证失败，无法访问系统资源").setCode(HttpStatus.UNAUTHORIZED));
    }

    /**
     * 对 actuator 健康检查接口 做账号密码鉴权
     */
    @Bean
    public SaServletFilter actuatorFilter() {
        String username = SpringUtils.getProperty("spring.cloud.nacos.discovery.metadata.username");
        String password = SpringUtils.getProperty("spring.cloud.nacos.discovery.metadata.userpassword");
        return new SaServletFilter()
            .addInclude("/actuator", "/actuator/**")
            .setAuth(obj -> {
                SaHttpBasicUtil.check(username + StringUtils.COLON + password);
            })
            // 不回显 Sa-Token 的原始报错
            .setError(e -> SaResult.error("认证失败").setCode(HttpStatus.UNAUTHORIZED));
    }

    /**
     * MCP 服务端端点的登录校验。
     * <p>
     * Spring AI 的 MCP 端点（默认 {@code /mcp}，SSE 模式还有 {@code /sse}、{@code /mcp/message}）是用路由函数注册的，
     * 不经过控制器注解鉴权，服务本身不会检查登录。微服务版里经网关访问（如 {@code /demo/mcp}）时网关会要求登录，
     * 但服务侧只校验网关转发的 same-token：能拿到 same-token 的内部调用、或关掉 {@code sa-token.check-same-token} 后直连服务，
     * 都能未登录调用所有 {@code @McpTool}。这里在服务侧再单独校验一次：必须带有效的登录令牌，且客户端 ID 与令牌一致，
     * 和网关对普通接口的要求相同。只在引入了 MCP 服务端（ruoyi-common-mcp）且没有关闭时生效。
     *
     * @return Sa-Token Servlet 过滤器
     */
    @Bean
    @ConditionalOnClass(name = "org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration")
    @ConditionalOnProperty(value = "spring.ai.mcp.server.enabled", havingValue = "true", matchIfMissing = true)
    public SaServletFilter mcpAuthFilter() {
        String streamable = StringUtils.blankToDefault(SpringUtils.getProperty("spring.ai.mcp.server.streamable-http.mcp-endpoint"), "/mcp");
        String sse = StringUtils.blankToDefault(SpringUtils.getProperty("spring.ai.mcp.server.sse-endpoint"), "/sse");
        String sseMessage = StringUtils.blankToDefault(SpringUtils.getProperty("spring.ai.mcp.server.sse-message-endpoint"), "/mcp/message");
        return new SaServletFilter()
            .addInclude(streamable, streamable + "/**", sse, sse + "/**", sseMessage, sseMessage + "/**")
            .setAuth(obj -> {
                StpUtil.checkLogin();
                String headerCid = SaHolder.getRequest().getHeader(LoginHelper.CLIENT_KEY);
                String paramCid = SaHolder.getRequest().getParam(LoginHelper.CLIENT_KEY);
                Object clientId = StpUtil.getExtra(LoginHelper.CLIENT_KEY);
                if (clientId == null || !StringUtils.equalsAny(clientId.toString(), headerCid, paramCid)) {
                    throw NotLoginException.newInstance(StpUtil.getLoginType(),
                        "-100", "客户端ID与Token不匹配", StpUtil.getTokenValue());
                }
            })
            .setError(e -> {
                SaHolder.getResponse().setStatus(HttpStatus.UNAUTHORIZED);
                SaHolder.getResponse().setHeader("Content-Type", SaTokenConsts.CONTENT_TYPE_APPLICATION_JSON);
                return SaResult.error("认证失败").setCode(HttpStatus.UNAUTHORIZED);
            });
    }

}
