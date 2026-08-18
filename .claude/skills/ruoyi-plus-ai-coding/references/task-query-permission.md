# 任务分型:联表查询与数据权限

适用:MPJ 联表、`@DataPermission`、复杂分页查询、数据范围控制和查询增强任务。
配套阅读:[backend.md](backend.md) 中的 Mapper、common-mybatis 规则。

## 核心原则

1. 优先看当前模块已有的 mapper 查询实现。
2. 涉及数据权限时优先复用 `@DataPermission` 与已有字段映射方式。
3. 复杂联表优先参考 MPJ 风格,不轻易改回手写零散 SQL。
4. 如果 `BaseMapperPlus + wrapper` 足够,不要额外补 XML。
5. wrapper 查询条件优先使用项目已有工具和命名,不自造查询 DSL。

## 重点关注的类与注解

- `BaseMapperPlus`、`MPJBaseMapper`
- `QueryBuilder`、`QueryBuilder.lambdaJoin(...)`
- `LambdaCrudChainWrapper`、`LambdaQueryBuilder`、`LambdaJoinQueryBuilder`、`LambdaQueryCondition`
- `@DataPermission`、`@DataColumn`

## 项目写法

- MPJ 联表查询沿用别名风格,例如 `QueryBuilder.lambdaJoin("u", SysUser.class)`。
- 带别名字段条件使用 `.eq("u", Entity::getField, value)`、`.orderByAsc("m", SysMenu::getOrderNum)`。
- 数据权限列名要和真实 SQL 别名一致,例如 `d.dept_id`、`u.create_by`。
- `ruoyi-system` 的用户、角色、菜单、部门查询常带角色状态、删除标识、部门权限过滤,修改前先读对应 mapper/service。
- 日期范围参数继续从 `bo.getParams()` 获取,避免前端 `addDateRange` 对不上。
- 简单查询默认留在 service wrapper;短小且复用性强的 mapper 默认方法可以保留在 mapper。

## 输出要求

- 明确说明查询是单表、联表还是带权限控制。
- 保持与当前模块 mapper 风格一致。
- 不要让查询参数风格和前端现有调用脱节。
- 不要为了"易读"移除已有数据权限、角色状态、删除标识过滤。
