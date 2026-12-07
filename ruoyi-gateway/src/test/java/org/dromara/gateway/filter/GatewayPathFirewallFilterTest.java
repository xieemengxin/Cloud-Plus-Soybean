package org.dromara.gateway.filter;

import org.dromara.gateway.config.properties.FirewallProperties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 网关路径防火墙：绕过写法 400，经网关访问 actuator（含转发到下游的）404，健康检查和正常路径放行
 */
@Tag("dev")
class GatewayPathFirewallFilterTest {

    private final GatewayPathFirewallFilter filter = new GatewayPathFirewallFilter(new FirewallProperties());

    /**
     * 执行一次过滤，返回响应；放行时 chain 里会记下请求
     */
    private Result run(String contextPath, String uri) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setContextPath(contextPath);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Result(response, chain);
    }

    private record Result(MockHttpServletResponse response, MockFilterChain chain) {
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/actuator;/env", "/system;/actuator/env", "/v3/api-docs;jsessionid=1",
        "/system/actuator%2Fenv", "/system/%2e%2e/actuator/env", "/resource/..%5cauth/code",
        "/a/%252e/b", "/a%00b", "/a/%3b/b", "//actuator/env", "/system//v3/api-docs",
        "/system/../actuator/env", "/system/./x", "/system/..", "/a\\b"
    })
    void 绕过写法返回400(String uri) throws Exception {
        Result r = run("", uri);
        assertEquals(400, r.response().getStatus(), uri);
        assertNull(r.chain().getRequest(), uri);
        assertTrue(r.response().getContentAsString().contains("\"code\":400"), uri);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // 经路由转发到下游服务的 actuator：网关去掉第一段后就是下游的 /actuator/**
        "/system/actuator/env", "/system/actuator", "/resource/actuator/heapdump", "/auth/actuator/busenv",
        "/demo/x/actuator/refresh", "/system/ACTUATOR/env",
        // 网关自己的端点，白名单以外的
        "/actuator", "/actuator/env", "/actuator/refresh", "/actuator/gateway/routes", "/Actuator/health"
    })
    void 经网关访问actuator返回404(String uri) throws Exception {
        Result r = run("", uri);
        assertEquals(404, r.response().getStatus(), uri);
        assertNull(r.chain().getRequest(), uri);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/", "/actuator/health", "/actuator/health/liveness", "/system/user/list", "/resource/oss/download/123",
        "/auth/login", "/monitor/online/abc123", "/system/actuatorConfig/list", "/static/a.b.c.png",
        "/system/user/%E4%B8%AD%E6%96%87"
    })
    void 放行正常路径和健康检查(String uri) throws Exception {
        Result r = run("", uri);
        assertNotNull(r.chain().getRequest(), uri);
        assertEquals(200, r.response().getStatus(), uri);
    }

    @Test
    void 带上下文路径时按去掉上下文后的路径匹配白名单() throws Exception {
        assertNotNull(run("/gw", "/gw/actuator/health").chain().getRequest());
        assertEquals(404, run("/gw", "/gw/actuator/env").response().getStatus());
    }

    @Test
    void 白名单可配置() throws Exception {
        FirewallProperties properties = new FirewallProperties();
        properties.setActuatorWhitelist(List.of("/actuator/health", "/actuator/info"));
        GatewayPathFirewallFilter custom = new GatewayPathFirewallFilter(properties);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/info");
        MockFilterChain chain = new MockFilterChain();
        custom.doFilter(request, new MockHttpServletResponse(), chain);
        assertNotNull(chain.getRequest());
        // 加了白名单也只对网关自己的端点有效，转发到下游的仍然拦截
        MockHttpServletResponse response = new MockHttpServletResponse();
        custom.doFilter(new MockHttpServletRequest("GET", "/system/actuator/info"), response, new MockFilterChain());
        assertEquals(404, response.getStatus());
    }

}
