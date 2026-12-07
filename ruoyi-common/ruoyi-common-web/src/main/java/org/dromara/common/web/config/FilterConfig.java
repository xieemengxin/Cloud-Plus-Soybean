package org.dromara.common.web.config;

import jakarta.servlet.DispatcherType;
import org.dromara.common.web.config.properties.XssProperties;
import org.dromara.common.web.filter.PathFirewallFilter;
import org.dromara.common.web.filter.XssFilter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;

/**
 * Filter配置
 *
 * @author Lion Li
 */
@AutoConfiguration
@EnableConfigurationProperties(XssProperties.class)
public class FilterConfig {

    /**
     * 注册请求路径防火墙，排在所有过滤器（包括鉴权）之前，拒绝 {@code ;}、编码的 {@code . / \}、{@code //}、{@code ..} 这类
     * 网关和框架理解不一致、可用来绕过路径规则的写法。确需关闭时配置 {@code security.firewall.enabled=false}。
     * <p>
     * 网关有同样的检查；服务侧这一层用来防绕过网关直连服务端口。
     *
     * @return 路径防火墙过滤器
     */
    @Bean
    @ConditionalOnProperty(value = "security.firewall.enabled", havingValue = "true", matchIfMissing = true)
    @FilterRegistration(
        name = "pathFirewallFilter",
        urlPatterns = "/*",
        order = FilterRegistrationBean.HIGHEST_PRECEDENCE,
        dispatcherTypes = DispatcherType.REQUEST
    )
    public PathFirewallFilter pathFirewallFilter() {
        return new PathFirewallFilter();
    }

    @Bean
    @ConditionalOnProperty(value = "xss.enabled", havingValue = "true")
    @FilterRegistration(
        name = "xssFilter",
        urlPatterns = "/*",
        order = FilterRegistrationBean.HIGHEST_PRECEDENCE + 1,
        dispatcherTypes = DispatcherType.REQUEST
    )
    public XssFilter xssFilter() {
        return new XssFilter();
    }

}
