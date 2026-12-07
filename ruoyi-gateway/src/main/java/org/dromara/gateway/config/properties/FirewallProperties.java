package org.dromara.gateway.config.properties;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * 网关路径防火墙配置
 *
 * @author security-hardening
 */
@Data
@NoArgsConstructor
@Configuration
@RefreshScope
@ConfigurationProperties(prefix = "security.firewall")
public class FirewallProperties {

    /**
     * 是否开启路径防火墙（默认开启）。开关只在启动时生效。
     */
    private Boolean enabled = true;

    /**
     * 允许经网关端口访问的 actuator 路径（Ant 风格，区分大小写）。
     * <p>
     * 只对网关自己的端点有意义：经路由转发到下游服务的 actuator（如 {@code /system/actuator/env}）一律拦截，
     * 监控中心是按注册中心里的实例地址直连各服务的，不经过网关路由。
     * 默认只放行健康检查；监控中心要读网关的更多端点时在这里追加（网关自己仍有 Basic Auth），
     * 或者给网关单独配置 {@code management.server.port}，只在内网开放。
     */
    private List<String> actuatorWhitelist = new ArrayList<>(List.of("/actuator/health", "/actuator/health/**"));

}
