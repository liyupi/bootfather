# 系统架构与工程设计规范（Architecture）

> [返回总览](../README.md) · [快速开始](./quickstart.md) · [AI 网关与 RAG](./ai-gateway-and-rag.md) · [新增标准模块 Cookbook](./cookbook/add-new-module.md)

BootFather 的架构目标是在保持企业级业务开发高效率的同时，避免“代码耦合上游 AI SDK 难以升级”、“插件卸不干净”与“多数据库切换痛苦”等常见工程债务。本文系统阐述 BootFather 的核心架构原则与自动化门禁机制。

---

## 1. 设计哲学：Capability Seams 与 Harness 架构美学

BootFather 在架构上系统吸收了现代 AI 工程底座（Harness 理念）与企业级领域驱动分层的核心思想：

1. **能力缝隙（Capability Seams）优先**：所有横切基础设施与外部易变技术均抽象为极简纯 Java 接口（Seam），业务模块只依赖接口而非具体实现。核心 Seam 清单如下：

| Seam 接口 | 所在模块 | 默认实现 | 可替换扩展实现 |
| :--- | :--- | :--- | :--- |
| `LlmChatProvider` | `bootfather-core-ai` | `OfflineMockLlmProvider` | `SpringAiMultiModelProvider`（唯一 ACL） |
| `EmbeddingProviderSeam` | `bootfather-core-ai` | `DeterministicHashEmbeddingProvider` | `SpringAiEmbeddingBridge`（真实模型） |
| `VectorStoreSeam` | `bootfather-core-ai` | `RoutingVectorStoreSeam` | `PgVectorStoreSeam` / `JdbcCosineVectorStoreSeam` |
| `AgentGraphEngineSeam` | `bootfather-core-ai` | `SpringAiAlibabaGraphEngine` | 任意 DAG / 状态图引擎实现 |
| `HighRiskToolApprovalSeam` | `bootfather-core-ai` | 默认记录态实现 | `WorkflowHighRiskToolApprovalAdapter`（`@Primary`） |
| `IdentityDirectorySeam` | `bootfather-core-auth` | `bootfather-core-system` IAM 目录 | 外部 LDAP / OIDC / 企业统一认证目录 |
| `OperatorContextProvider` | `bootfather-core-framework` | 系统兜底操作人 | `SaTokenOperatorContextProvider` |
| `ObjectStorageProvider` | `bootfather-core-infra` | `LocalDiskStorageProvider` | `S3CompatibleStorageProvider`（MinIO/OSS/COS） |
| `DistributedLockService` | `bootfather-core-framework` | `RedissonDistributedLockService` | `LocalFallbackLockService`（无 Redis 降级） |
| `NotificationChannelSeam` | `bootfather-core-infra` | 脱敏本地日志实现（零静默外发） | 短信 / 邮件 / 企微 / 钉钉 / 飞书渠道 |

2. **Model-Visible ⟺ Logged（不可篡改可观测原则）**：发往外部大模型或外部 AI 平台（如 Dify / RAGFlow）的**脱敏后真实输入**、命中的护栏摘要、模型回复、Token 消耗与延迟必须 100% 原子追加至企业自有数据库表 `bf_ai_event_log`，禁止静默丢弃，也禁止未经显式授权向外部远端发送任何遥测数据（`bootfather.telemetry.enabled=false`）。
3. **可逆插件装配（Everything is a Plugin）**：所有可选业务能力（`bootfather-module-*`）均通过 `@ConditionalOnProperty` 与 Capability Seam 单向接入内核；关闭配置开关或从 `bootfather-server/pom.xml` 直接移除依赖后，内核与其余模块保持零报错编译运行。
4. **默认强安全（Secure by Default）**：所有管理接口、AI 控制台、MCP Server 端点与动态表单接口默认强制 Sa-Token 登录与细粒度权限校验；`PathNormalizationSecurityFilter` 位于鉴权之前拦截 `..`、`//`、`;`、`%2e`、`%2f`、`%5c`、`%00` 等路径绕过载荷并校验写请求 `Origin`。

---

## 2. AI 防腐层（ACL）与 ArchUnit 5 条自动化红线

上游大模型 SDK 与 Spring AI 版本迭代频繁。为防止一次框架小版本变更冲击数十个业务模块，BootFather 采用严格的 **AI 防腐层（Anti-Corruption Layer）** 隔离策略：

```mermaid
flowchart LR
    BIZ["业务模块 & 行业模板\n(core-system / codegen / templates)"] --> CORE_AI["bootfather-core-ai\n纯净领域契约 Seams\n0 Spring AI 依赖"]
    CORE_AI -. SPI / Bean 注入 .-> ACL["bootfather-ai-adapter-springai\n唯一允许导入 Spring AI 与 Spring AI Alibaba 的模块"]
    ACL --> SAI["Spring AI 2.1.0\nDeepSeek / OpenAI / Ollama"]
    ACL --> SAA["Spring AI Alibaba 2.1.0.1\nDashScope / StateGraph"]
    GUARD["ArchitectureGuardTest\nArchUnit 1.5.1 CI 硬门禁"] -. 阻断任何越界导入 .-> BIZ
    GUARD -. 阻断任何越界导入 .-> CORE_AI
```

`bootfather-server/src/test/java/com/bootfather/server/arch/ArchitectureGuardTest.java` 在每次 `mvn test` 时强制校验以下 **5 条不可违背的架构红线**：

| # | 红线名称 | 强制校验规则 | 守护目标 |
| :---: | :--- | :--- | :--- |
| 1 | **AI 防腐层唯一入口** | 除 `..adapter.springai..` 之外，全仓任何类禁止依赖 `org.springframework.ai..` 或 `com.alibaba.cloud.ai..` | 抵御上游 AI 框架 API 破坏性升级，业务层零感知 |
| 2 | **严格分层隔离** | `..web..` 包及所有 `*Controller` 类严禁直接依赖 `..mapper..` | 保证事务、审计、权限与多租户逻辑收敛在 Service 层 |
| 3 | **Jakarta EE 11 纯净性** | 全仓严禁导入历史 `javax.servlet..` 与 `javax.persistence..` | 保障 Spring Boot 4.2 / Jakarta EE 11 纯净运行 |
| 4 | **100% 净室原创命名** | 自动阻断历史上常见第三方脚手架的特征类名 | 保持代码库 100% 独立原创与清晰领域命名 |
| 5 | **可逆插件零横向耦合** | `module-ai-bridge`、`module-pay`、`module-social-sso`、`module-chatbi`、`module-workflow` 之间严禁互相依赖 | 保证任意插件可独立开关或物理删除，杜绝网状依赖 |

---

## 3. 真正可开关的多租户架构（`bootfather-core-tenant`）

许多企业内部系统不需要 SaaS 多租户，但又希望未来具备 SaaS 化能力。BootFather 通过 `bootfather.tenant.enabled` 提供**双模式零侵入切换**：

- **开启模式（`bootfather.tenant.enabled=true`，默认）**：
  1. `bootfather-core-tenant` 自动通过 Stage 1 预留的 `MyBatisPlusInterceptorCustomizer` 缝隙，将 `TenantLineInnerInterceptor` 注册在 `PaginationInnerInterceptor` **之前**（避免分页计数漏算租户条件）；
  2. `TenantResolutionFilter` 从当前认证主体与请求头 `X-Tenant-Id` 解析租户上下文；若非平台管理员企图伪造其他租户 ID，直接阻断并返回 **HTTP 403 `T0101`（`TENANT_ISOLATION_VIOLATION`）**；
  3. 后台定时任务、跨租户运维脚本可通过 `TenantContext.executeAsTenant(tenantId, supplier)` 或 `TenantContext.executeIgnoringTenant(supplier)` 在显式受控作用域内执行，`finally` 块自动恢复原上下文，杜绝线程污染（同时兼容 JDK 21 虚拟线程）。
- **关闭模式（`bootfather.tenant.enabled=false`）**：
  - 不装配 `TenantLineInnerInterceptor` 与 `TenantResolutionFilter`，全部业务表以默认 `tenant_id = 0` 运行，单租户内网部署实现零性能与心智负担。

---

## 4. 双原生数据库与信创方言架构

`DatabaseDialectDetector`（位于 `bootfather-core-framework`）在应用启动时基于 JDBC URL 与 `DataSource` 元数据自动探测当前活跃方言 `DatabaseVendor`：

| `DatabaseVendor` | MyBatis-Plus `DbType` | 原生 `pgvector` | 标识符引号 | 适用场景 |
| :--- | :--- | :---: | :---: | :--- |
| `MYSQL` | `DbType.MYSQL` | `false` | `` ` `` | 默认零门槛主力库（MySQL 8.x） |
| `POSTGRESQL` | `DbType.POSTGRE_SQL` | `true` | `"` | AI 向量检索一等公民（PostgreSQL 17 + `pgvector`） |
| `DM8` | `DbType.DM` | `false` | `"` | 达梦 DM8 信创部署 |
| `KINGBASE` | `DbType.KINGBASE_ES` | `false` | `"` | 人大金仓 KingbaseES 信创部署 |
| `OCEANBASE` | `DbType.OCEAN_BASE` | `false` | `` ` `` | OceanBase MySQL 租户模式 |
| `H2` | `DbType.H2` | `false` | `"` | 轻量内存单元测试 |

关键工程落点：
- **双库同步迁移**：`bootfather-server/src/main/resources/db/migration/mysql/` 与 `postgresql/` 保持表名、字段名与种子 ID 一一对应（`V1–V8`）；
- **防误删保护**：MyBatis-Plus 统一开启 `BlockAttackInnerInterceptor` 阻断无条件全表 `UPDATE` / `DELETE`；
- **通用实体基类**：所有业务实体继承 `AuditableEntity`（雪花主键 `id`、`tenantId`、`createdAt/By`、`updatedAt/By`、逻辑删除 `deleted`、乐观锁 `version`），审计字段经 `OperatorContextProvider` 自动填充；
- **多级缓存与反序列化安全**：`MultiLevelCacheService` 组合 Caffeine L1 与 Redisson 4 L2，强制采用 Jackson 3（`tools.jackson.databind.ObjectMapper`）JSON 文本编解码（`StringCodec`），彻底消除 JDK 原生反序列化安全风险。

---

## 5. 契约驱动与多语言同构演进（OpenAPI 3.1）

BootFather 坚持 **Spec-Driven Polyglot Platform** 契约设计，保证前端 `ui-admin`、移动端与未来 Go / Python / TypeScript 后端服务共享统一契约：

### 统一响应信封 `ApiResponse<T>`

```json
{
  "code": "0",
  "message": "操作成功",
  "data": {},
  "traceId": "bf-9c71e2a0f4b84d2c",
  "timestamp": 1764734400000
}
```

### 统一分页结构 `PageResult<T>`

```json
{
  "items": [],
  "total": 42,
  "page": 1,
  "pageSize": 20,
  "totalPages": 3
}
```

### 分段语义错误码（`StandardErrorCode`）

| 分段前缀 | 领域语义 | 典型错误码与 HTTP 状态 |
| :---: | :--- | :--- |
| `0` | 成功 | `0`（HTTP 200） |
| `A` | 认证与鉴权 | `A0100` 未登录(401)、`A0101` 无权限(403)、`A0102` 账号锁定(423)、`A0103` 凭证错误(401)、`A0104` 弱口令(400) |
| `B` | 业务与输入校验 | `B0100` 参数非法(400)、`B0101` 校验失败(400)、`B0404` 不存在(404)、`B0409` 冲突(409)、`B0429` 限流(429) |
| `T` | 多租户隔离 | `T0100` 缺少租户(400)、`T0101` 越权访问(403)、`T0102` 租户停用(403) |
| `AI` | AI 治理、MCP 与问数 | `AI0100` 护栏拦截(400)、`AI0101` 配额超限(429)、`AI0102` 模型不可用(503)、`AI0201` MCP 步数熔断(400)、`AI0301` ChatBI 非法 SQL(403) |
| `S` | 平台内部状态 | `S0423` 分布式锁超时(423)、`S0500` 内部异常(500，绝不回传内部堆栈) |

### TraceId 防日志伪造

`TraceIdFilter` 对外部传入的 `X-Trace-Id` 执行严格正则校验 `^[a-zA-Z0-9\-_]{8,64}$`，直接拦截含换行符的 CRLF 日志注入载荷；请求结束在 `finally` 中清理 MDC，并随响应头回写 `X-Trace-Id` 便于端到端排障。
