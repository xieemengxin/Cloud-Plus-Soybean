package org.dromara.common.core.utils;

import java.util.Locale;

/**
 * 请求路径防火墙的判定规则。
 * <p>
 * 网关、鉴权过滤器按字符串前缀匹配路径，而 Servlet 容器和 Spring MVC 会再做一次规范化（去掉分号参数、解码、合并斜杠、
 * 解析 ./..），两边看到的路径不一样就能绕过：比如 {@code /actuator;/env}、{@code /api/%2e%2e/actuator/env}、
 * {@code //actuator/env}。这里只判断「需要规范化才能读懂」的路径，只看路径部分，不管查询参数。
 * <p>
 * 服务侧的 {@code PathFirewallFilter}（ruoyi-common-web）和网关的 {@code GatewayPathFirewallFilter} 共用这一份规则，
 * 网关不依赖 ruoyi-common-web，所以规则放在 core 里。
 *
 * @author security-hardening
 */
public final class PathFirewallUtils {

    /**
     * 原始路径（未解码）里出现就拒绝的片段，比较时统一转小写
     */
    private static final String[] BLOCKED_RAW = {
        ";",        // 路径参数：/actuator;/env、/v3/api-docs;jsessionid=1
        "%2e",      // 编码的 .
        "%2f",      // 编码的 /
        "%5c",      // 编码的 \
        "%25",      // 二次编码
        "%00",      // 空字节
        "%3b",      // 编码的 ;
        "\\",       // 反斜杠
        "//",       // 多余斜杠：//actuator/env、/api//v3/api-docs
        "/./",
        "/../",
    };

    private PathFirewallUtils() {
    }

    /**
     * 判断原始路径是否需要拒绝。
     *
     * @param rawUri 未解码的请求路径（不含查询参数）
     * @return true 表示拒绝
     */
    public static boolean isBlocked(String rawUri) {
        if (rawUri == null) {
            return false;
        }
        String uri = rawUri.toLowerCase(Locale.ROOT);
        for (String s : BLOCKED_RAW) {
            if (uri.contains(s)) {
                return true;
            }
        }
        // 以 /. 或 /.. 结尾，同样是目录跳转
        return uri.endsWith("/.") || uri.endsWith("/..");
    }

    /**
     * 判断路径里是否有名为 actuator 的段（不区分大小写），比如 {@code /actuator/env}、{@code /system/actuator/env}。
     * <p>
     * 只按 {@code /} 切分判断，调用前应先用 {@link #isBlocked(String)} 排除编码、分号这类写法。
     *
     * @param rawUri 未解码的请求路径（不含查询参数）
     * @return true 表示路径指向 actuator 端点
     */
    public static boolean hasActuatorSegment(String rawUri) {
        if (rawUri == null) {
            return false;
        }
        for (String segment : rawUri.split("/")) {
            if ("actuator".equalsIgnoreCase(segment)) {
                return true;
            }
        }
        return false;
    }

}
