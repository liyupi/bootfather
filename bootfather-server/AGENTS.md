# bootfather-server/AGENTS.md — 服务端装配、双库迁移与架构门禁局域铁律

> 本文件遵循 DeepSeek Harness 模块局域守则模式，适用于 `bootfather-server`（应用主入口、配置文件、Flyway 迁移、ArchUnit 红线测试与全量集成测试）。

## 1. 双库 Flyway 迁移与信创脚本同步铁律

- **`V1..V14` 永久不可变**：已落地的 14 个版本（覆盖 50 张 `bf_*` 表）严禁直接修改历史 SQL（会破坏已有环境 Flyway Checksum）。
- **下一次迁移必须为 `V15__<desc>.sql`**：新增任何表结构或种子数据时，**必须成对创建完全同名的脚本**：
  - `src/main/resources/db/migration/mysql/V15__<desc>.sql`
  - `src/main/resources/db/migration/postgresql/V15__<desc>.sql`
- **四库同步更新**：除 Flyway 双库迁移外，必须同步增量更新仓库根目录下的全量与信创初始化脚本：
  - `docs/sql/mysql/bootfather-mysql-full.sql`
  - `docs/sql/postgresql/bootfather-pg-full.sql`
  - `docs/sql/dm8/bootfather-dm8-init.sql`（达梦 DM8，无 `pgvector`）
  - `docs/sql/kingbase/bootfather-kingbase-init.sql`（人大金仓，无 `pgvector`）
- **信创 Profile 约定**：`application-dm8.yml` 与 `application-kingbase.yml` 保持 `spring.flyway.enabled: false`，且**严禁在开源 `pom.xml` 中打包商业闭源 JDBC 驱动**；若新增表，同步更新 `XinchuangDialectCompatibilityTest` 中的表数量校验。

## 2. 种子数据主键值预留规则（防撞号）

编写 `V15+` 迁移脚本插入默认种子数据时，**必须查照 [../REPO_MAP.md](../REPO_MAP.md) 第 3 节**，从安全预留号段起编：
- 权限/菜单 `bf_iam_permission`：已用 `300..400`, `410..411`, `420..421`, `430..435` ➔ **新增长项用 `440+`**
- 角色权限绑定 `bf_iam_role_permission`：已用 `501..545`, `560`, `570`, `580..587` ➔ **新增长项用 `590+`**
- 部门 `110+` / 岗位 `160+` / 角色 `210+` / 用户 `410+` / 用户角色 `610+` / 租户 `1010+` / 插件种子 `9800+`

## 3. ArchUnit 5 大不可违背门禁（`ArchitectureGuardTest`）

位于 `src/test/java/com/bootfather/server/arch/ArchitectureGuardTest.java`，**严禁删除、放宽或 `@Disabled` 任何规则**：

1. `onlySpringAiAdapterMayImportSpringAi`：仅 `..adapter.springai..` 允许导入 `org.springframework.ai..` / `com.alibaba.cloud.ai..`
2. `controllersMustNotDependOnMappers`：`..web..` 与 `*Controller` 严禁直接依赖 `..mapper..`
3. `noLegacyJavaxEnterpriseImports`：全仓严禁 `javax.servlet..` / `javax.persistence..`
4. `forbidCompetitorSignatureClassNames`：严禁竞品特征类名前缀与子串（`RuoYi` / `Jeecg` / `AjaxResult` / `TableDataInfo` / `LoginBody` / `yudao` / `vben`）
5. `peerOptionalModulesMustStayDecoupled`：5 个 `bootfather-module-*` 插件之间严禁横向直接依赖

## 4. 可逆插件开关与零遥测装配铁律

- **全部 5 个可选业务插件开关**（`application.yml`）：
  - `bootfather.plugins.ai-bridge.enabled` (`BF_PLUGIN_AI_BRIDGE_ENABLED`)
  - `bootfather.plugins.pay.enabled` (`BF_PLUGIN_PAY_ENABLED`)
  - `bootfather.plugins.social-sso.enabled` (`BF_PLUGIN_SOCIAL_SSO_ENABLED`)
  - `bootfather.plugins.chatbi.enabled` (`BF_PLUGIN_CHATBI_ENABLED`)
  - `bootfather.plugins.workflow.enabled` (`BF_PLUGIN_WORKFLOW_ENABLED`)
- 新增第 6 个业务插件时，必须在 `application.yml` 提供开关、在控制器与服务上加 `@ConditionalOnProperty`，并在 `PluginsDisabledReversibleTest` 中补充“全关零残留 Bean + 核心服务 200 OK”的回归断言。
- **零遥测硬约束**：`application.yml` 必须永久保持 `bootfather.telemetry.enabled: false`，且 `application-*.yml` 不得将其设为 `true`。
- **虚拟线程与 OpenAPI 3.1**：保持 `spring.threads.virtual.enabled: true`（由 `VirtualThreadConcurrencyTest` 200 并发压测守护）与 `springdoc.api-docs.version: OPENAPI_3_1` + `/scalar`。

## 5. 验证命令

```bash
# 快速门禁（含 Checkstyle + ArchUnit + Core-8 可逆编译 + Flyway 双库对齐检查，在仓库根目录执行）
./scripts/verify-all.sh --quick

# 全量集成回归（需本地 Docker MySQL 13306 + PG17 15432 + Redis 16379 运行中）
./scripts/verify-all.sh
```
