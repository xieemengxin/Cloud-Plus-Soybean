---
name: ruoyi-plus-ai-coding
description: RuoYi-Cloud-Plus 仓库编码规范。只要在本仓库内新增或修改 Java 后端代码就应使用本 skill,包括:新增 CRUD 模块、补 entity/bo/vo/mapper/service/controller、MyBatis-Plus/MPJ 查询、数据权限、缓存、翻译/JSON 增强、Excel 导入导出、修改 ruoyi-common 公共能力、Dubbo/ruoyi-api 远程契约、Gateway/Auth/Nacos/Seata 等 Cloud 能力、补充 JavaDoc 注释,以及与后端接口配套的 Vue 3 + TypeScript 前端骨架。即使用户没有点名本 skill,只要任务涉及上述场景就应触发;触发后先按任务分型读取对应 reference,再阅读目标模块真实代码和 generator 模板。
---

# RuoYi-Cloud-Plus AI 编码规范

先对齐代码生成器产物,再叠加仓库里真实业务代码已经形成的更强约定。

## 适用场景

- 新增标准 CRUD 模块,或根据表结构补齐 entity、bo、vo、mapper、service、controller。
- 修改已有模块的查询、校验、导入导出、数据权限、事务逻辑。
- 修改 `ruoyi-common` 公共能力,例如 mybatis 查询构造器、translation、json enhance、excel、oss、redis、web 配置。
- 修改 Cloud 专属能力,例如 `ruoyi-api` 远程契约、Dubbo provider/consumer、Gateway/Auth、Nacos 配置约定、Seata 分布式事务、服务间数据权限透传。
- 补充或修正 JavaDoc 注释。
- 在 system、workflow、job、resource、ai 等模块内按现有约定扩展业务代码。
- 为后端新增接口同步补前端 `api/types/index.vue` 骨架。

不适用:基础框架升级、Spring Boot 主版本迁移、与当前分层明显不同的实验性模块、第三方中间件深度接入、完全脱离 generator 体系的独立子系统。这些任务不要机械套用本 skill 的 CRUD 规则。

## 执行流程

1. 先按下面的"任务分型与文档路由"判断任务类型,读取对应 reference;不一次性展开所有文档。
2. 确认目标模块,优先复用同模块中最近似功能的写法。
3. 新增标准 CRUD 代码前,先读取 `ruoyi-modules/ruoyi-gen/src/main/resources/fm/` 下的模板。
4. 命名和分层保持与仓库一致:`domain` entity、`domain.bo`、`domain.vo`、`mapper`、`service`、`service.impl`、`controller`。
5. 优先在生成器结构上扩展,不要自行发明新的分层。
6. 修改 `ruoyi-system`、`ruoyi-workflow` 这类复杂模块前,先阅读同类现有实现——这些模块通常比生成器默认产物多出数据权限、联表、缓存、安全校验等逻辑。
7. 修改 `ruoyi-common` 公共模块前,先阅读同包接口、实现类和调用点,优先保持已有 API 语义与兼容性。
8. 只补注释或文档时,不运行无关格式化,不重排 import,不改代码逻辑。

## 任务分型与文档路由

先判断任务属于哪一类,再读取对应文档;一个任务可能同时命中多类(例如"CRUD + 数据权限"),按需组合阅读。

| 任务类型 | 判断依据 | 先读 |
| --- | --- | --- |
| 标准单表 CRUD | 新增单表 CRUD、从表结构补 entity/bo/vo/mapper/service/controller | [references/task-crud.md](references/task-crud.md) + [references/backend.md](references/backend.md) |
| 复杂模块增强 | 修改 `system`、`workflow` 等已有较重业务逻辑的模块 | [references/task-module-enhancement.md](references/task-module-enhancement.md) + [references/backend.md](references/backend.md) |
| 联表与数据权限 | MPJ 联表、`@DataPermission`、复杂分页、数据范围控制 | [references/task-query-permission.md](references/task-query-permission.md) + [references/backend.md](references/backend.md) |
| 公共基础模块 | 修改 `ruoyi-common` 下的 mybatis、translation、json、excel、oss、dubbo、seata 等 | [references/task-common-infrastructure.md](references/task-common-infrastructure.md) + [references/backend.md](references/backend.md) |
| Cloud 能力 | Dubbo、`ruoyi-api` 契约、Gateway/Auth、Nacos、Seata、服务间调用与边界 | [references/cloud.md](references/cloud.md) |
| JavaDoc 注释 | 只要求补充或修正注释,不改行为 | [references/task-javadoc.md](references/task-javadoc.md) |
| 前端联动 | 同步补 Vue、TypeScript、api、types 或页面骨架 | [references/frontend.md](references/frontend.md) |
| 任务边界不清 | 需要标准调用方式或对照典型场景 | [references/examples.md](references/examples.md) |

reference 用来约束实现方式和自检范围;发生冲突时,仍以当前模块真实代码和实际调用点为准。

## 优先级规则

发生冲突时按下面顺序决策:

1. 当前模块内最近似业务代码。
2. 当前仓库公共基础模块约定,例如 `common-mybatis`、`common-core`、`common-web`。
3. 代码生成器模板(`ruoyi-modules/ruoyi-gen/src/main/resources/fm/`)。
4. 通用 Spring Boot / MyBatis-Plus 习惯。

也就是说:同模块已有成熟实现时优先复用;没有现成代码时再参考 generator 模板;不要因为"更通用"就覆盖掉项目已形成的强约定。

## 仓库通用规则

- 遵循 [`.editorconfig`](../../../.editorconfig):UTF-8、LF,默认 4 空格,JSON/YAML 为 2 空格。
- 不要把 `BaseMapperPlus`、`PageQuery`、`PageResult`、`R`、`MapstructUtils`、`StringUtils`、`StreamUtils` 等项目工具类替换成临时自造方案。
- 仓库已使用 `List.of(...)` 的地方,数组转列表优先继续沿用。
- import、注解顺序、文件结构以附近代码为准,不要顺手重排整个文件。
- 只有在业务逻辑不直观时才加简短注释。
- 默认直接产出可落地代码,而不是只给抽象建议。
- 修改公开 API 前先查调用点;公共模块优先保持方法签名、泛型、返回值和异常语义兼容。

## 决策规则

- 围绕单表的标准 CRUD,尽量贴近生成器默认产物。
- 目标模块已存在自定义校验、数据权限、事务、缓存、Excel 导入导出、联表查询等逻辑时,在此基础上扩展,不要为了"简洁"把它们削平。
- 附近 controller 接口已带权限、日志、防重、加密、分组校验等注解时,新接口默认同步保持一致。
- BO 或 VO 需要字段校验、翻译、Excel 注解时,优先参考同模块同用途对象,不要机械套通用注解。
- 修改公共基础模块时,优先保持公开 API 兼容,新增能力要查调用点和同包风格。
- 任务只涉及注释时,默认补 JavaDoc 并保持实现不变;框架覆写方法不强行重复注释,除非业务语义不直观。

## 目录映射

标准后端模块结构与 generator 模板对应关系:

| 产物 | 模板 |
| --- | --- |
| `domain/Entity.java` | `fm/java/domain.java.ftl` |
| `domain/bo/EntityBo.java` | `fm/java/bo.java.ftl` |
| `domain/vo/EntityVo.java` | `fm/java/vo.java.ftl` |
| `mapper/EntityMapper.java` | `fm/java/mapper.java.ftl` |
| `service/IEntityService.java` | `fm/java/service.java.ftl` |
| `service/impl/EntityServiceImpl.java` | `fm/java/serviceImpl.java.ftl` |
| `controller/EntityController.java` | `fm/java/controller.java.ftl` |
| 自定义 XML mapper 起点 | `fm/xml/mapper.xml.ftl` |

## 输出要求

- 后端分层完整,不直接在 controller 里堆业务逻辑。
- BO/VO/Entity 职责分明。
- 查询、分页、删除校验、写入校验逻辑闭环完整。
- 权限、日志、防重、事务、数据权限尽量贴近同模块现有实现。
- 如果同步改前端,前端 API 路径和后端接口保持一致。

## 快速检查清单

- 包路径和 `@RequestMapping` 与模块保持一致;权限标识遵循 `${module}:${business}:${action}`。
- Mapper 继承 `BaseMapperPlus<Entity, Vo>`。
- 手写 Service 注入 Mapper 时使用具体业务短名;generator 模板按类名首字母小写命名,例如 `SysRoleMapper` 生成 `sysRoleMapper`。
- Service 按场景返回 `PageResult` 或 `List<Vo>`。
- 查询优先使用 `QueryBuilder.lambda(...)` 构造 `LambdaQueryWrapper`,复杂模块沿用 `QueryBuilder.lambdaJoin(...)` 的 MPJ 联表风格。
- 公共 Mapper 链式能力优先沿用 `QueryBuilder.lambda(...)`、`QueryBuilder.lambdaJoin(...)`、`LambdaCrudChainWrapper`、`LambdaQueryBuilder`、`LambdaJoinQueryBuilder`、`LambdaQueryCondition` 的 `IfPresent` / `IfText` / `IfNotEmpty` 风格。
- 翻译能力优先沿用 `TranslationInterface` + `@TranslationType` + `@Translation`,批量翻译实现 `translationBatch`,避免退化成逐条查询。
- JSON 响应增强优先沿用 `JsonFieldProcessor` 的 `collect` / `prepare` / `process` 三阶段模型。
- Cloud 服务间调用优先通过 `ruoyi-api-*` 的 `RemoteXxxService` 契约和 `@DubboReference` / `@DubboService`,不要跨模块直接注入对方 mapper/service。
- 涉及跨服务写入、文件上传、消息推送、工作流联动时,检查是否需要 `@GlobalTransactional`、Dubbo 降级 `mock/stub`、数据权限上下文透传和 Nacos/Gateway 配置。
- BO 使用 `@AutoMapper(target = Entity.class, reverseConvertGenerate = false)`;VO 使用 `@AutoMapper(target = Entity.class)`。
- 前端 API 路径与后端路由完全对应;前端列表页优先沿用 generator 模板里的 `useLoading`、`useSearchReset`、`useTableSelection`、`useFormDialog`、`useDateRangeQuery`、`modal.confirm`、`requestDownload`、`useDict`、`pagination` 等工具。
