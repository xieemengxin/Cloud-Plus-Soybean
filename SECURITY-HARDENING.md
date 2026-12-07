# 安全加固说明（2026-12，微服务版）

起因：基于本框架单体版的一个项目，测试环境后台被 AI 智能体自动渗透了 10 天。对方先认出这是若依（`/prod-api/`、`/captchaImage`、`/v3/api-docs` 等特征路径），然后用默认密码登进后台，再利用后台自带的功能读配置、读日志、偷密钥、探测内网。单体版（Single-Plus-Soybean）已经做完一组框架层加固，这里把同样的 17 项等价移植到微服务版，并补上微服务版特有的问题（Spring Cloud 的管理端点、经网关路由访问下游 actuator）。

## 一、改动清单

| # | 问题 | 改法 | 微服务版改动位置 | 相关配置 |
|---|---|---|---|---|
| 1 | MCP 服务端端点（`/mcp`）用路由函数注册，不经控制器注解鉴权。经网关访问时网关要求登录，但服务侧只校验网关转发的 same-token，能拿到 same-token 的内部调用、或关掉 `check-same-token` 后直连服务，**未登录就能调用所有 `@McpTool`** | 服务侧单独加 Sa-Token 过滤器：要求有效登录令牌，客户端 ID 与令牌一致；只在引入了 MCP 服务端时生效 | `ruoyi-common-security` 的 `SecurityConfiguration#mcpAuthFilter`（目前只有 `ruoyi-demo` 开了 MCP 服务端） | `spring.ai.mcp.server.*` |
| 2 | 在线用户接口返回令牌原值（`tokenId`），拿到就能冒充对方 | 只返回令牌的 SHA-256 摘要；强退时按摘要反查 | `ruoyi-system` `SysUserOnlineController` | — |
| 3 | 存储配置原样返回 SecretKey | 只返回掩码 `******`；不改就沿用原值；改了访问站点或 AccessKey 必须重填；改状态只写状态字段 | `ruoyi-resource` `SysOssConfigServiceImpl`；前端 `oss-config-operate-drawer.vue` | — |
| 4 | 上传不限扩展名，Content-Type 用客户端传的值（html、svg 能在存储域名下执行脚本） | 扩展名白名单；Content-Type 按扩展名由服务端决定 | `ruoyi-resource` `SysOssServiceImpl` | `oss.upload.allowed-extensions` |
| 5 | 登录日志、操作日志能被删除、清空（入侵者用来抹痕迹） | 默认禁止 | `ruoyi-system` `SysLoginInfoController`、`SysOperlogController` | `security.audit-log.deletable`（默认 false） |
| 6 | 操作日志、请求日志只过滤了几个密码字段 | 递归过滤 secretKey、clientSecret、apiKey、privateKey、token 等 | `ruoyi-common-core` `SystemConstants.EXCLUDE_PROPERTIES`（操作日志切面和网关请求日志共用） | — |
| 7 | `/system/config/configKey/{key}` 任何登录用户都能读任意参数（含初始密码） | 公开名单内的键对所有人开放，其余要 `system:config:query` 权限 | `ruoyi-system` `SysConfigController` | `security.public-config-keys` |
| 8 | 网关、鉴权和 Spring 对 `;`、`%2e`、`%2f`、`//`、`..` 的理解不一致，可绕过路径规则 | 网关和服务各加一层路径防火墙，排在鉴权之前，直接拒绝这类路径（400） | 规则：`ruoyi-common-core` `PathFirewallUtils`；服务侧：`ruoyi-common-web` `PathFirewallFilter` + `FilterConfig`；网关：`GatewayPathFirewallFilter` | `security.firewall.enabled`（默认 true） |
| 9 | actuator 全部开放（`include: '*'`，含 Spring Cloud 的 env 写入、refresh、restart、busenv、busshutdown 等写操作），健康检查带组件明细，监控账号是公开的 ruoyi/123456；经网关 `/system/actuator/env` 还能打到下游服务 | 只开放 health、不显示明细；所有端点最多只读；明确关闭 Spring Cloud 和网关的管理端点；网关拦截经它访问的 actuator（见第三节） | Nacos `application-common.yml`；网关 `GatewayPathFirewallFilter`；Nacos `ruoyi-gateway.yml` | `management.*`、`security.firewall.actuator-whitelist` |
| 10 | 代码生成能列出所有数据源的库表结构 | 默认关闭，只在 dev 环境打开 | `ruoyi-gen` `GenController`、`ruoyi-gen/src/main/resources/application.yml`（dev 文档） | `gen.enabled` |
| 11 | 生产环境开着接口文档（网关白名单里 `/*/v3/api-docs` 还不用登录） | prod 环境关闭 springdoc | Nacos `application-common.yml` 末尾 `on-profile: prod` 文档 | `springdoc.api-docs.enabled` |
| 12 | 报错回显 Spring 原始信息、Java 类型名、参数名、SpEL 表达式、Sa-Token 原始报错（含令牌值） | 对外只给通用提示，细节只写服务端日志 | 服务侧 `GlobalExceptionHandler`、`SecurityConfiguration#actuatorFilter`；网关 `AuthFilter`、`GatewayExceptionHandler`；`SaTokenExceptionHandler#notLoginMessage`（网关复用） | — |
| 13 | 登录时「账号不存在」和「密码错误」提示不同，可枚举账号 | 统一走密码错误计数和提示，并做一次等价哈希校验让耗时一致；停用状态在密码正确后才提示 | `ruoyi-auth` `PasswordAuthStrategy`；Dubbo 接口新增 `RemoteUserService#selectPasswordByUserName`（`ruoyi-system` 实现） | — |
| 14 | 接口加密：RSA-1024 + AES-ECB（无完整性校验），而且前端打包了 RSA **私钥** | 换成 X25519 + HKDF-SHA256 + AES-256-GCM，前端只放服务端公钥（见第四节） | `ruoyi-common-encrypt`（`ApiCryptoUtils`、`CryptoFilter` 等，各服务里解密，网关只透传请求头）；前端 `src/utils/api-crypto.ts`、`src/service/request/index.ts` | `api-decrypt.*`、`VITE_APP_API_PUBLIC_KEY` |
| 15 | 模板自带的默认凭证（admin/admin123、初始密码 123456、JWT 密钥、加密密钥、监控账号 ruoyi/123456、Redis/RabbitMQ ruoyi123、Nacos nacos/nacos 等）部署时容易忘记换 | 新增启动检查：生产环境检测到默认值拒绝启动，其他环境告警；数据库里的默认密码可用环境变量一次性修复（见第五节） | `ruoyi-system` `DefaultCredentialGuard` | `security.default-credential-check` |
| 16 | 前端打包产物带模块名（`login-xxx.js`、`swagger-xxx.js`），暴露后台页面和框架 | 产物文件名只用哈希 | 前端 `vite.config.ts` | — |
| 17 | 部署用 nginx 没有拦截编码绕过路径，也没屏蔽文档；actuator 只拦得住前两段，`/prod-api/system/actuator/env` 能穿过去 | 新增坏路径拦截；任意一段是 actuator 都拦；屏蔽各服务的接口文档路径 | `script/docker/nginx/conf/nginx.conf` | — |

## 二、和单体版的结构差异及对应处理

| 方面 | 单体版 | 微服务版（本仓库） | 处理 |
|---|---|---|---|
| 网关 | 无 | `ruoyi-gateway` 是 **Spring Cloud Gateway Server MVC**（Servlet + Jetty，不是 WebFlux） | 网关的路径防火墙因此也是 Servlet 过滤器（`OncePerRequestFilter`，`HIGHEST_PRECEDENCE`，排在 Sa-Token 鉴权 `-100` 和路由之前）。规则放在 `ruoyi-common-core` 的 `PathFirewallUtils`，网关和服务共用一份，网关不需要依赖 `ruoyi-common-web` |
| 登录鉴权 | 服务里的 Sa-Token 拦截器 | 网关统一校验登录；服务只校验网关带过来的 same-token，控制器靠注解鉴权 | MCP 端点在服务侧补登录校验（第 1 项）；路径防火墙网关、服务各一层（服务那层防绕过网关直连端口） |
| 配置 | `application*.yml` 按 profile 分文件 | Nacos：`application-common.yml`（所有服务共用）+ 各服务 `{服务名}.yml`，没有按 profile 分文件 | 生产关闭接口文档用 Nacos 多文档 YAML 的 `spring.config.activate.on-profile: prod`（已按 Spring Boot 4.1 和 Spring Cloud Alibaba 2025.1 源码核实：Nacos 加载器按文档拆分属性源，Boot 对每个属性源判断 on-profile）；代码生成开关放在 `ruoyi-gen` 自己的 `application.yml` 的 dev 文档里（Nacos 不设置 `gen.enabled`，所以本地值生效） |
| 存储配置和上传 | `ruoyi-system` | `ruoyi-resource` | 同样的改法挪到 `ruoyi-resource` |
| 登录 | 同一进程里直接查库 | `ruoyi-auth` 经 Dubbo 调 `ruoyi-system` 的 `getUserInfo(username)`，它对不存在、停用直接抛不同的错 | 新增 Dubbo 方法 `selectPasswordByUserName`：只返回密码哈希，不存在返回 null、不判断停用；密码校验通过后再调原来的 `getUserInfo`（停用在这里才报）。失败的登录只走一次轻量查询，不再先构建完整的登录用户（权限、角色等） |
| 默认凭证检查 | `ruoyi-admin` | 只有 `ruoyi-system` 能访问 `sys_user`、`sys_config` | 放在 `ruoyi-system`；只能检查它加载到的配置（`application-common.yml`、`datasource.yml`、`ruoyi-system.yml`），其他服务独有的默认值见第五节末尾，需要人工核对 |
| 监控账号 | `spring.boot.admin.client.*` | 各服务 actuator 的 Basic Auth 账号在 `spring.cloud.nacos.discovery.metadata.username/userpassword`（监控中心从注册中心元数据读取） | 启动检查改为检查这个配置项 |
| 网关报错 | — | 网关自己的 `AuthFilter`、`GatewayExceptionHandler` 原样回显 Sa-Token 和 Spring 的报错 | 一并改为通用提示（未登录类按类型给提示，和服务侧 `SaTokenExceptionHandler` 同一套文字） |
| 测试 | `ruoyi-admin` 有测试依赖 | 只有 `ruoyi-demo` 有测试依赖 | 两组单元测试放在 `ruoyi-demo/src/test/java/org/dromara/test/security/`；网关加了 test 作用域的 `spring-boot-starter-test`，测试在 `ruoyi-gateway/src/test/` |

## 三、Spring Cloud 相关的额外处理（actuator）

微服务版引入了 Spring Cloud（context、bus、loadbalancer）和 Spring Boot Admin 监控中心，actuator 的风险比单体版大得多：

- Spring Cloud Context 带了能改配置、重启的端点：`env` 的 POST 写入（`WritableEnvironmentEndpoint`）、`refresh`、`restart`、`pause`、`resume`。
- Spring Cloud Bus 带了 `busenv`（往**所有服务**广播改配置）、`busrefresh`、`busshutdown`（关掉所有服务）。
- 原配置 `include: '*'`，只有一个 Basic Auth，账号是公开的 ruoyi/123456。
- 网关路由按前缀转发并去掉第一段，`/system/actuator/env` 到了 `ruoyi-system` 就是 `/actuator/env`；网关对这个路径只要求登录，任何登录用户在请求参数里带令牌、请求头里带 Basic Auth 就能打过去。nginx 原来的 `^(/[^/]*)?/actuator` 只拦前两段，`/prod-api/system/actuator/env` 拦不住。

处理（Nacos `application-common.yml`，所有服务含网关、监控中心共用）：

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health            # 对外只开放 health
    access:
      max-permitted: read-only     # 所有端点最多只读：即使以后误把 exposure 改成 '*'，写操作也不可用
  endpoint:
    health:
      show-details: never
    env:
      post:
        enabled: false             # Spring Cloud 的 env 写入。2025.1（commons 5.0.2）默认已关，显式关掉
    refresh/restart/pause/resume/busrefresh/busenv/busshutdown/shutdown/gateway:
      access: none                 # 实际配置里是逐个写的
```

配置项已按本项目实际版本核实：Spring Boot 4.1.0 的 `management.endpoints.access.max-permitted`、`management.endpoint.<id>.access`（`enabled` 写法 3.4 起已废弃）；Spring Cloud Context 5.0.2 的 `WritableEnvironmentEndpointAutoConfiguration` 条件是 `management.endpoint.env.post.enabled`；端点 id `restart`（默认就是 NONE）、`pause`、`resume`、`refresh`、`busrefresh`、`busenv`、`busshutdown` 均从 jar 里核对过。本项目用的 Gateway Server MVC 5.0.2 **没有** `gateway` 路由管理端点（CVE-2022-22947 那类 SpEL 注入入口只在 WebFlux 版），`gateway.access: none` 是为将来换成 WebFlux 版留的。关掉这些端点不影响 Nacos 配置热更新（走 `RefreshEvent` 和 `ContextRefresher`，不经端点）和消息总线的远程事件。

网关：`GatewayPathFirewallFilter` 对路径里任意一段是 `actuator`（不区分大小写）的请求返回 404，只放行 `security.firewall.actuator-whitelist` 里网关自己的路径（默认 `/actuator/health`、`/actuator/health/**`，仍要过网关原有的 Basic Auth）。经路由转发到下游的 actuator 一律拦截——监控中心是按注册中心里的实例地址直连各服务的，不需要经过网关路由。

nginx：任意一段是 actuator 都返回 403。

### 监控中心（ruoyi-monitor）需要更多端点时

默认配置下监控中心只能看到各服务的在线状态（health，无明细）。要看指标、日志、线程等，**按服务**在对应的 Nacos 配置（`{服务名}.yml`）里打开，不要改 `application-common.yml` 一刀切：

```yaml
management:
  endpoints:
    web:
      exposure:
        # 按需挑选；env、configprops、heapdump、mappings、beans 不建议开，确需排查时临时开、用完关
        include: health,info,metrics,loggers,logfile,threaddump
  endpoint:
    health:
      show-details: always   # 只在服务端口仅内网可达时这样配
```

同时：

1. 先把监控账号换成强密码：`application-common.yml` 的 `spring.cloud.nacos.discovery.metadata.username/userpassword`，以及 `ruoyi-snailjob-server.yml`、`ruoyi-snailai-server.yml` 里覆盖的同名配置；监控中心自己的登录账号是 `ruoyi-monitor.yml` 的 `spring.security.user.*`。
2. `max-permitted: read-only` 保持不动：监控中心查看端点都是读操作。在监控页面上改日志级别属于写操作，需要时临时把该服务的 `max-permitted` 调成 `unrestricted`（上面那些 `access: none` 保留），用完改回。
3. 服务端口只对内网和监控中心开放。网关自己的端点要给监控中心看，要么在 `security.firewall.actuator-whitelist` 里追加对应路径（仍有 Basic Auth，但网关端口是对外的，不建议），要么给网关单独配置 `management.server.port` 并且只在内网放通——注意 Sa-Token 的 Basic Auth 过滤器注册在主端口上，单独的管理端口要确认是否仍受保护，最稳妥的是这个端口只在内网可达。
4. 用了 `ruoyi-common-prometheus` 的服务要把 `prometheus` 加进 exposure。

## 四、接口加密第 2 版（不兼容旧前端）

协议和单体版**完全一致**（后端 `ApiCryptoUtils`、`CryptoFilter` 等和前端 `src/utils/api-crypto.ts`、`src/service/request/index.ts` 与单体版逐字节相同）：

1. 服务端持有一把 X25519 私钥，前端只内置对应公钥。
2. 前端每次加密请求临时生成一对 X25519 密钥，临时公钥（32 字节 Base64）放在请求头 `encrypt-key` 里。
3. 双方算出同一个共享密钥，HKDF-SHA256 派生两把 32 字节密钥：salt = 临时公钥 ‖ 服务端公钥，info 分别是 `api-encrypt-v2:request`、`api-encrypt-v2:response`。
4. 请求体、响应体用 AES-256-GCM 加密，格式为 Base64(12 字节 nonce ‖ 密文 ‖ 16 字节标签)。密文被改动会解密失败。响应头 `encrypt-key: v2` 只作标记。

微服务版里解密在各服务的 `CryptoFilter` 里做（`@ApiEncrypt` 目前在 `ruoyi-auth` 的登录、注册和 `ruoyi-system` 的改密码、重置密码上），网关只透传 `encrypt-key` 请求头、响应头（CORS 已暴露全部响应头）。所有服务共用 `application-common.yml` 里的同一对密钥。

前端用 `@noble/curves`、`@noble/ciphers`、`@noble/hashes`（纯 JS、经过审计），不依赖 WebCrypto，内网 http 部署也能用。

生成密钥：

```bash
openssl genpkey -algorithm X25519 -out api.pem
openssl pkey -in api.pem -outform DER | tail -c 32 | base64          # 私钥 → 环境变量 API_DECRYPT_PRIVATE_KEY（所有引入了 ruoyi-common-encrypt 的服务）
openssl pkey -in api.pem -pubout -outform DER | tail -c 32 | base64  # 公钥 → 前端 VITE_APP_API_PUBLIC_KEY（后端 API_DECRYPT_PUBLIC_KEY 可选）
```

也可以直接改 Nacos `application-common.yml` 里的 `api-decrypt.privateKey`（Nacos 本身要有强密码，见下一节）。仓库里的默认密钥和单体版是同一对开发密钥，生产必须更换。

基于本框架的已有项目升级时，前后端要一起发布：旧前端（RSA）发来的加密请求会被新后端拒绝。

说明：这一层加密是叠在 HTTPS 之上的，传输安全主要靠 HTTPS；它的作用是不让密码明文出现在浏览器开发者工具、代理和日志里。

## 五、生产部署前必做

`ruoyi-system` 在生产环境（profile 含 `prod`）启动时会检查下面这些，有任何一项是模板默认值就拒绝启动，并列出问题：

| 检查项 | 在哪改 |
|---|---|
| `sa-token.jwt-secret-key` | Nacos `application-common.yml`，配成随机长字符串 |
| `api-decrypt.privateKey` | 按第四节生成；前端 `VITE_APP_API_PUBLIC_KEY` 一起换 |
| `spring.cloud.nacos.discovery.metadata.userpassword`（actuator 监控账号，默认 123456） | Nacos `application-common.yml` |
| `spring.cloud.nacos.password`（默认 nacos） | 根 `pom.xml` 的 `nacos.password`（打包时写进各服务的 `application.yml`），Nacos 服务端同步修改 |
| `spring.data.redis.password`、`spring.rabbitmq.password`（默认 ruoyi123） | Nacos `application-common.yml` |
| 主数据源密码（`root`、`123456`、`password` 这类） | Nacos `datasource.yml` |
| `mybatis-encryptor.password` | 开启字段加密时检查 |
| 仍是种子密码的账号（admin/admin123、其余演示账号 666666） | 设置 `SECURITY_INIT_ADMIN_PASSWORD`（至少 12 位）后启动 `ruoyi-system`：admin 改成这个密码，其他仍是种子密码的账号自动停用 |
| 参数 `sys.user.initPassword` 仍是 123456 | 设置 `SECURITY_INIT_USER_PASSWORD`（至少 12 位）后启动自动替换 |

修复完把 `SECURITY_INIT_*` 两个环境变量删掉；多实例部署时只需一个实例带着它们启动一次。确需临时跳过检查：`security.default-credential-check=warn`（不建议）。

**`ruoyi-system` 看不到、需要人工核对的默认值**（都在 `script/config/nacos/` 下）：

- `ruoyi-monitor.yml`：`spring.security.user.password: 123456`（监控中心登录）。
- `ruoyi-snailjob-server.yml`、`ruoyi-snailai-server.yml`：各自覆盖的 `metadata.userpassword: 123456`。
- `ruoyi-job.yml`：`snail-job.token`；`ruoyi-ai.yml`：`snail-ai.token`；`ruoyi-snailai-server.yml`：`SNAIL_AI_CRYPTO_KEY` 默认值、存储 `secret-key: minioadmin`。
- `ruoyi-auth.yml`：`justauth` 里的示例 client-secret。
- `datasource.yml` 里 `job`、`ai`、`workflow` 等其他数据源的密码。
- `ruoyi-demo` 的 `mqtt.client.password`。

## 六、新增配置项

| 配置项 | 默认 | 说明 |
|---|---|---|
| `security.firewall.enabled` | true | 路径防火墙（网关、各服务分别读自己的配置） |
| `security.firewall.actuator-whitelist` | `/actuator/health`、`/actuator/health/**` | 只对网关有效：允许经网关端口访问的网关自身 actuator 路径（Ant 风格，区分大小写）。写在 Nacos `ruoyi-gateway.yml` |
| `security.audit-log.deletable` | false | 是否允许删除、清空审计日志（`ruoyi-system`） |
| `security.public-config-keys` | `sys.oss.previewListResource,sys.account.registerUser,sys.account.captchaEnabled` | 所有登录用户都能按键读取的参数（`ruoyi-system`） |
| `security.default-credential-check` | prod：fail；其他：warn | 默认凭证检查方式（fail、warn、off，`ruoyi-system`） |
| `security.init-admin-password` | — | 一次性修复 admin 默认密码 |
| `security.init-user-password` | — | 一次性修复 `sys.user.initPassword` |
| `oss.upload.allowed-extensions` | 常见图片、文档、压缩包、音视频 | 允许上传的扩展名（`ruoyi-resource`）；html、htm、svg、js、php、apk、exe 等不在内 |
| `gen.enabled` | false（dev 为 true） | 代码生成（`ruoyi-gen`） |
| `api-decrypt.privateKey` / `publicKey` | 开发用默认密钥 | X25519 密钥（32 字节 Base64），生产必须更换 |
| `management.endpoints.access.max-permitted` | read-only | 所有 actuator 端点最多只读 |

## 七、没有改、需要使用方注意的

- 网关白名单 `security.ignore.whites` 里的 `/*/v3/api-docs` 不需要登录（和单体版放行 `/*/api-docs` 一致，没动）。生产环境 springdoc 已关闭、nginx 也已屏蔽；dev、test 环境仍然是不登录就能看全部接口文档，这类环境如果对外开放，建议把这一条从白名单里去掉。
- 白名单放行了 `/snail-chat/**`、`/api/snail/chat/**`（snail-ai 第三方组件）。开启 snail-ai 前确认它自己的鉴权。
- 各服务端口、Nacos、Redis、RabbitMQ、Dubbo 端口必须只在内网可达。服务侧虽然有 same-token 校验，但 actuator 只有 Basic Auth；Dubbo 接口本身没有鉴权（如 `RemoteUserService` 能按用户名取到密码哈希，这在改动前的 `getUserInfo` 里也一样）。`dubbo.custom.log-level` 调成 `full` 会把返回值（含密码哈希）写进日志，生产不要这样配。
- 前端默认客户端 ID（`e5cd7e4891bf95d1d19206ce24a7b32e`）、接口前缀 `/prod-api`、存储前缀 `RY_` 是若依的公开特征，新项目建议改掉。
- 业务代码里凡是「让服务器去请求一个后台可配置的地址」的功能（接第三方接口、抓取图片等），都要自己做出站校验：禁止内网和回环地址，改地址必须重填密钥。框架只处理了自带的存储配置。
- 其他登录方式（短信、邮箱、社交、小程序）仍按原逻辑报「用户不存在」，和单体版一样只改了账号密码登录。

## 八、验证

已做：

- 编译：JDK 21、系统 Maven 3.9.9 离线（`-o`）编译全部模块，通过。
- 单元测试（`-Dmaven.test.skip=false`，surefire 按 `@Tag("dev")` 分组）：
  - `ruoyi-demo/src/test/java/org/dromara/test/security/`：`ApiCryptoUtilsTest`（RFC 7748 测试向量、加解密往返、篡改检测、非法公钥）4 个、`PathFirewallFilterTest`（26 种路径写法）26 个，全部通过。
  - `ruoyi-gateway/src/test/java/org/dromara/gateway/filter/GatewayPathFirewallFilterTest`：绕过写法 400、经网关访问 actuator（含转发到下游的、大小写变体）404、健康检查和正常路径放行、上下文路径、白名单可配置，共 38 个，全部通过。
- 前后端互通：用本仓库装好的 noble 库生成加密请求，本仓库编译出的 `ApiCryptoUtils` 用 Nacos 里的默认私钥解开，响应密钥两边一致；Nacos 默认私钥和前端 `.env` 里的公钥是一对。
- 前端：`pnpm install --no-frozen-lockfile`、`pnpm typecheck`、`pnpm build` 通过；产物文件名全是 8 位哈希（部分带 rolldown 去重用的数字后缀），没有模块名；产物里没有 RSA 密钥、jsencrypt；改过的前端文件 `oxlint` 无告警。
- nginx：用本地 `nginx:1.27-alpine` 镜像 `nginx -t` 通过；起临时容器实测 `/prod-api/system/actuator/env`、`/prod-api/actuator/health`、`/snail-ai/actuator/env` 返回 403，`/prod-api/system/v3/api-docs` 等返回 404，`;`、`%2e%2e`、`%2F` 返回 400，正常路径（含中文编码路径、`actuatorConfig` 这类只是包含 actuator 字样的路径）照常转发到网关。

**没做运行测试**：没有起 Nacos、Redis、MySQL 和整套微服务，以下行为只经过编译和代码核对，部署前需要在测试环境逐项验证：MCP 登录校验、在线用户摘要和强退、存储配置掩码、上传白名单、审计日志禁删、参数按键读取权限、actuator 收紧后的实际暴露情况（含监控中心显示）、Nacos 多文档 `on-profile` 生效（生产关闭接口文档）、`gen.enabled` 开关、报错文字、登录防枚举（含停用账号）、新旧前端加密互通、默认凭证检查拒绝启动和一次性修复。
