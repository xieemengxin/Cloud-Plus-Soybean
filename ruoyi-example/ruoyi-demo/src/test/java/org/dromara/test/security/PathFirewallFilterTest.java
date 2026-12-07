package org.dromara.test.security;

import org.dromara.common.web.filter.PathFirewallFilter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 路径防火墙：12-07 测试环境被探测时用过的绕过写法都要拦下，正常路径放行
 */
@Tag("dev")
class PathFirewallFilterTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "/actuator;/env", "/api;actuator/health", "/;/actuator/health", "/v3/api-docs;jsessionid=1",
        "/actuator%2Fenv", "/api/actuator%2fenv", "/api/%2e%2e/actuator/env", "/api/app/%2E%2E/dao/list",
        "/api/app/..%5cauth/code", "/a/%252e/b", "/a%00b", "/a/%3b/b",
        "//actuator/env", "/api//v3/api-docs", "/api/../actuator/env", "/api/./x", "/api/app/..", "/a\\b"
    })
    void 拦截绕过写法(String uri) {
        assertTrue(PathFirewallFilter.isBlocked(uri), uri);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/", "/system/user/list", "/resource/oss/download/123", "/auth/login", "/monitor/online/abc123",
        "/static/a.b.c.png", "/workflow/definition/1", "/system/user/%E4%B8%AD%E6%96%87"
    })
    void 放行正常路径(String uri) {
        assertFalse(PathFirewallFilter.isBlocked(uri), uri);
    }

}
