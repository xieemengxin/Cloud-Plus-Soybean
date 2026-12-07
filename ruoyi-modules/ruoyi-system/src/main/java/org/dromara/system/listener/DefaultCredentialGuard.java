package org.dromara.system.listener;

import cn.hutool.crypto.digest.BCrypt;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.helper.DataPermissionHelper;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.bo.SysConfigBo;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.ISysConfigService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 启动时检查框架模板自带的默认凭证。
 * <p>
 * 模板里的默认账号密码、默认密钥是公开的（代码仓库、文档里都有），部署时忘了换，就等于没设密码。
 * 生产环境（profile 含 prod）检测到默认值直接拒绝启动，其他环境只打警告。
 * 可用 {@code security.default-credential-check=fail|warn|off} 覆盖默认行为。
 * <p>
 * 微服务版放在 ruoyi-system：只有它能访问 sys_user、sys_config。配置项只能检查本服务加载到的
 * （Nacos 的 application-common.yml、datasource.yml、ruoyi-system.yml），各服务共用的密钥都在 application-common.yml 里；
 * 只出现在其他服务配置里的默认值（监控中心登录密码、snail-job/snail-ai 令牌等）见根目录 SECURITY-HARDENING.md，需要人工核对。
 * <p>
 * 数据库里的默认值可以在启动时直接修复（只在显式配置了下面的参数时才会动数据）：
 * <ul>
 *     <li>{@code security.init-admin-password}（环境变量 SECURITY_INIT_ADMIN_PASSWORD）：把仍是种子密码的 admin
 *     改成这个密码，其他仍是种子密码的账号一律停用。至少 12 位。</li>
 *     <li>{@code security.init-user-password}（环境变量 SECURITY_INIT_USER_PASSWORD）：替换参数
 *     {@code sys.user.initPassword}（导入用户时的初始密码）。至少 12 位。</li>
 * </ul>
 * 改完之后把这两个环境变量删掉即可。多实例部署时只需一个实例带着它们启动一次。
 *
 * @author security-hardening
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class DefaultCredentialGuard implements ApplicationRunner {

    /**
     * 初始化脚本（script/sql）里种子账号的密码哈希（admin/admin123、其余演示账号 666666）
     */
    private static final Set<String> SEED_PASSWORD_HASHES = Set.of(
        "$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2",
        "$2a$10$b8yUzN0C71sbz.PhNOCgJe.Tu1yWC3RNrTyjSQ8p1W0.aaUXUJ.Ne"
    );

    /**
     * 模板里接口加密默认私钥的 SHA-256（不在代码里再放一遍原文）
     */
    private static final String DEFAULT_API_PRIVATE_KEY_SHA256 = "f14a07198df654dc46d4c415703ee56b927ed8e5a94d541f38b4735a34971230";

    private static final String INIT_PASSWORD_KEY = "sys.user.initPassword";
    private static final String DEFAULT_INIT_PASSWORD = "123456";
    private static final String ADMIN = "admin";
    private static final int MIN_PASSWORD_LENGTH = 12;

    private final Environment env;
    private final SysUserMapper userMapper;
    private final ISysConfigService configService;

    @Override
    public void run(ApplicationArguments args) {
        boolean prod = env.acceptsProfiles(Profiles.of("prod"));
        String mode = env.getProperty("security.default-credential-check", prod ? "fail" : "warn");
        if ("off".equalsIgnoreCase(mode)) {
            return;
        }
        List<String> problems = new ArrayList<>();
        checkConfig(problems);
        checkSeedUsers(problems);
        checkInitPassword(problems);
        if (problems.isEmpty()) {
            return;
        }
        String message = "检测到框架模板自带的默认凭证（这些值是公开的，等于没设）：\n  - "
            + String.join("\n  - ", problems)
            + "\n配置项请在 Nacos 配置或环境变量里换掉；数据库里的默认密码可设置 SECURITY_INIT_ADMIN_PASSWORD、"
            + "SECURITY_INIT_USER_PASSWORD 后重启 ruoyi-system 自动修复。确需跳过可设置 security.default-credential-check=warn。";
        if ("fail".equalsIgnoreCase(mode)) {
            throw new IllegalStateException(message);
        }
        log.warn(message);
    }

    /**
     * 检查配置里的默认密钥和默认密码（本服务能看到的部分，主要来自 Nacos 的 application-common.yml、datasource.yml）。
     *
     * @param problems 问题列表
     */
    private void checkConfig(List<String> problems) {
        String jwt = env.getProperty("sa-token.jwt-secret-key");
        if (StringUtils.isBlank(jwt) || "abcdefghijklmnopqrstuvwxyz".equals(jwt)) {
            problems.add("sa-token.jwt-secret-key（登录令牌签名密钥，所有服务共用）为空或是模板默认值");
        }
        if (isTrue("api-decrypt.enabled")) {
            String key = env.getProperty("api-decrypt.privateKey");
            if (StringUtils.isBlank(key) || DEFAULT_API_PRIVATE_KEY_SHA256.equals(DigestUtil.sha256Hex(key.trim()))) {
                problems.add("api-decrypt.privateKey（接口加密私钥）是模板默认值，前端 VITE_APP_API_PUBLIC_KEY 要一起换");
            }
        }
        // 各服务 actuator 的 Basic Auth 账号（监控中心用它读端点），微服务版放在注册中心元数据里
        String monitorPassword = env.getProperty("spring.cloud.nacos.discovery.metadata.userpassword");
        if (StringUtils.isBlank(monitorPassword) || "123456".equals(monitorPassword)) {
            problems.add("spring.cloud.nacos.discovery.metadata.userpassword（actuator 监控账号）为空或是默认值 123456");
        }
        if ("nacos".equals(env.getProperty("spring.cloud.nacos.password"))) {
            problems.add("spring.cloud.nacos.password 是 Nacos 默认密码 nacos（拿到 Nacos 就拿到了所有服务的全部配置和密钥）");
        }
        if (isTrue("mybatis-encryptor.enable") && StringUtils.isBlank(env.getProperty("mybatis-encryptor.password"))) {
            problems.add("mybatis-encryptor.password（字段加密密钥）为空");
        }
        if ("ruoyi123".equals(env.getProperty("spring.data.redis.password"))) {
            problems.add("spring.data.redis.password 是模板默认值 ruoyi123");
        }
        if ("ruoyi123".equals(env.getProperty("spring.rabbitmq.password"))) {
            problems.add("spring.rabbitmq.password（消息总线）是模板默认值 ruoyi123");
        }
        String dbPassword = env.getProperty("spring.datasource.dynamic.datasource.master.password");
        if (Set.of("root", "123456", "password").contains(StringUtils.blankToDefault(dbPassword, ""))) {
            problems.add("主数据源密码是常见默认值（datasource.yml）");
        }
    }

    /**
     * 检查仍在使用种子密码的账号；配置了 security.init-admin-password 时直接修复。
     *
     * @param problems 问题列表
     */
    private void checkSeedUsers(List<String> problems) {
        List<SysUser> users = DataPermissionHelper.ignore(() -> userMapper.lambda()
            .in(SysUser::getPassword, SEED_PASSWORD_HASHES)
            .eq(SysUser::getStatus, SystemConstants.NORMAL)
            .list());
        if (users.isEmpty()) {
            return;
        }
        String newPassword = env.getProperty("security.init-admin-password");
        if (StringUtils.length(newPassword) < MIN_PASSWORD_LENGTH) {
            problems.add("账号 " + String.join("、", users.stream().map(SysUser::getUserName).toList())
                + " 仍是初始化脚本里的默认密码");
            return;
        }
        String hash = BCrypt.hashpw(newPassword);
        for (SysUser user : users) {
            if (ADMIN.equals(user.getUserName())) {
                DataPermissionHelper.ignore(() -> userMapper.lambda()
                    .set(SysUser::getPassword, hash)
                    .eq(SysUser::getUserId, user.getUserId())
                    .update());
                log.warn("账号 admin 的默认密码已按 security.init-admin-password 修改，请删除该配置");
            } else {
                DataPermissionHelper.ignore(() -> userMapper.lambda()
                    .set(SysUser::getStatus, SystemConstants.DISABLE)
                    .eq(SysUser::getUserId, user.getUserId())
                    .update());
                log.warn("账号 {} 仍是默认密码，已停用", user.getUserName());
            }
        }
    }

    /**
     * 检查导入用户时使用的初始密码参数；配置了 security.init-user-password 时直接修复。
     *
     * @param problems 问题列表
     */
    private void checkInitPassword(List<String> problems) {
        String current = configService.selectConfigByKey(INIT_PASSWORD_KEY);
        if (!DEFAULT_INIT_PASSWORD.equals(current)) {
            return;
        }
        String newPassword = env.getProperty("security.init-user-password");
        if (StringUtils.length(newPassword) < MIN_PASSWORD_LENGTH) {
            problems.add("参数 " + INIT_PASSWORD_KEY + "（导入用户的初始密码）仍是默认值 123456");
            return;
        }
        SysConfigBo bo = new SysConfigBo();
        bo.setConfigKey(INIT_PASSWORD_KEY);
        bo.setConfigValue(newPassword);
        configService.updateConfig(bo);
        log.warn("参数 {} 已按 security.init-user-password 修改，请删除该配置", INIT_PASSWORD_KEY);
    }

    private boolean isTrue(String key) {
        return Boolean.parseBoolean(env.getProperty(key, "false"));
    }

}
