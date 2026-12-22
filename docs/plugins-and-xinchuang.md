# 5 大可插拔业务插件与信创部署指南

> [返回总览](../README.md) · [快速开始](./quickstart.md) · [系统架构](./architecture.md) · [MCP 与 Agent Graph](./mcp-and-agent-graph.md)

BootFather 践行 **「Everything is a Plugin（一切皆可逆插件）」** 原则：5 个高频企业级扩展插件均作为独立 Maven 模块交付，彼此 **0 横向依赖**（由 ArchUnit 强制校验），且支持配置一键开关或直接物理卸载。本文同时提供**达梦 DM8** 与 **人大金仓 KingbaseES** 的完整信创部署指南。

---

## 1. 五大可逆业务插件全景

### 1.1 `bootfather-module-ai-bridge` — 外部 AI 编排平台纳管桥接

- **核心定位**：不强迫企业推倒重来，无缝纳管企业既有的 **Dify Workflow**、**RAGFlow 检索器** 与 **阿里云百炼（Bailian）应用**，统一补齐 RBAC、多租户、出站 PII 脱敏与本地不可篡改审计。
- **关键机制**：
  - 外部平台 API Key 采用国密 SM4-CBC 加密落库 `bf_ai_bridge_connector`；
  - 所有出站调用强制先穿过 `PiiRedactionGuard` 脱敏再转发，调用轨迹与耗时完整落库本地 `bf_ai_event_log`；
  - 内置 `mock://` 协议支持离线无网联调与自动化测试。
- **配置开关**：`bootfather.plugins.ai-bridge.enabled=true`（环境变量 `BF_PLUGIN_AI_BRIDGE_ENABLED`）
- **核心端点**：`/api/v1/plugins/ai-bridge/connectors`、`POST /api/v1/plugins/ai-bridge/connectors/{id}/invoke`

### 1.2 `bootfather-module-chatbi` — AST 只读安全问数与 ECharts 可视化

- **核心定位**：自然语言问数（Text-to-SQL）+ 图表自动渲染，但绝不允许 LLM 生成的 SQL 裸奔直连生产数据库。
- **JSqlParser 5.4 AST 安全门禁（`ChatBiSqlAstValidator`）**：
  - **拒绝注释与堆叠注入**：拦截 `--`、`/* */`、`#` 注释与多语句分号；
  - **严格单条只读 `SELECT`**：语法树级拦截 `INSERT` / `UPDATE` / `DELETE` / `DROP` / `ALTER` / `TRUNCATE`、`SELECT ... INTO`、写操作 CTE（`WITH x AS (DELETE ...)`）以及 `FOR UPDATE` / `LOCK IN SHARE MODE` 锁表子句；
  - **表级 & 列级白名单**：遍历 `FROM`、`JOIN`、`UNION`、子查询与 CTE 引用的全部物理表，按当前用户角色核对 `bf_chatbi_policy` 授权表与允许列；
  - **全局敏感列硬黑名单**：即使策略漏配，永远拦截 `password_hash`、`api_key_encrypted`、`phone_encrypted`、`secret_key_encrypted`、`private_key_encrypted` 等 9 类敏感密文列，并对含禁止列的表禁用 `SELECT *`；
  - **高危函数拦截 & 行数钳制**：拦截 `sleep` / `pg_sleep` / `load_file` / `dblink` / `xp_cmdshell` 等 15 个高危系统函数，自动将缺失或超限的 `LIMIT` 钳制为 `LIMIT <= 200`；违规一律返回 **HTTP 403 `AI0301`（`AI_CHATBI_UNSAFE_SQL`）**。
- **配置开关**：`bootfather.plugins.chatbi.enabled=true`（环境变量 `BF_PLUGIN_CHATBI_ENABLED`）
- **核心端点**：`/api/v1/plugins/chatbi/**`（策略管理、SQL 安全预检、自然语言问数与查询审计日志）

### 1.3 `bootfather-module-pay` — 多渠道统一支付中心

- **核心定位**：统一封装 **微信支付（WeChat Pay）**、**支付宝（Alipay）** 与 **Stripe** 收银、异步通知回调、退款与对账汇总能力。
- **资金级安全机制**：
  - 公开回调入口 `POST /api/v1/pay/webhooks/{channel}` 支持 `X-Pay-Signature`、`Stripe-Signature`、`X-Wechat-Signature`、`X-Alipay-Signature` 请求头，采用**常量时间 HMAC-SHA256 验签**防止时序攻击；
  - 基于 `DistributedLockService`（Redisson 4）+ 唯一事件表 `bf_pay_webhook_event` 实现并发重复回调 100% 幂等去重；
  - 密钥通过环境变量注入（`BF_PAY_WECHAT_WEBHOOK_SECRET`、`BF_PAY_ALIPAY_WEBHOOK_SECRET`、`BF_PAY_STRIPE_WEBHOOK_SECRET`）。
- **配置开关**：`bootfather.plugins.pay.enabled=true`（环境变量 `BF_PLUGIN_PAY_ENABLED`）
- **核心端点**：`/api/v1/plugins/pay/**`（下单、退款、对账汇总 `GET /reconcile/summary`）与 `POST /api/v1/pay/webhooks/{channel}`

### 1.4 `bootfather-module-social-sso` — 第三方社交/政企 SSO 与审批机器人

- **核心定位**：提供 **微信 / 企业微信 / 钉钉 / 飞书** 统一 OAuth SSO 授权 Seam、账号绑定/解绑管理及 Markdown 群机器人审批通知推送。
- **配置开关**：`bootfather.plugins.social-sso.enabled=true`（环境变量 `BF_PLUGIN_SOCIAL_SSO_ENABLED`）
- **核心端点**：`/api/v1/plugins/social/providers`、`/bindings`、`/bindings/authorize-url`、`/bot/notify`

### 1.5 `bootfather-module-workflow` — 轻量审批流与高危 MCP HITL 适配器

- **核心定位**：面向常见业务审批与 AI 高危操作复核的轻量化工作流引擎（零外部重型 BPM 负担）。
- **核心能力**：
  - 支持串行/并行节点、**会签（`AND_SIGN`）**、**或签（`OR_SIGN`）**、**审批通过（approve）**、**驳回（reject）**、**转办（transfer）** 与 **退回（return）**；
  - 内置 `WorkflowHighRiskToolApprovalAdapter`（`@Primary` 实现 `HighRiskToolApprovalSeam`），在启用本插件时自动接管高危 `@BootFatherMcpTool(requireApproval = true)` 审批流转。
- **配置开关**：`bootfather.plugins.workflow.enabled=true`（环境变量 `BF_PLUGIN_WORKFLOW_ENABLED`）
- **核心端点**：`/api/v1/plugins/workflow/definitions`、`/instances`、`/tasks/{taskId}/{approve|reject|transfer|return}`

---

## 2. 插件可逆关闭与彻底卸载指南

BootFather 在设计之初即通过 `PluginsDisabledReversibleTest` 与纯 Core 8 模块编译门禁验证了两种级别的“无痛卸载”：

### 方式一：运行时配置热关闭（保留依赖，零残余 Bean）

所有插件的 `@AutoConfiguration` 及内部全部 `@Component` / `@Service` / `@RestController` 均绑定 `@ConditionalOnProperty`。关闭任意插件只需在 `application.yml` 或环境变量中设为 `false`：

```yaml
bootfather:
  plugins:
    ai-bridge:
      enabled: false
    chatbi:
      enabled: false
    pay:
      enabled: false
    social-sso:
      enabled: false
    workflow:
      enabled: false
```

关闭后：对应 Controller 路由、Service Bean 与高危审批 `@Primary` 适配器彻底不注册，核心系统平滑运行且高危 MCP 审批自动退回 `core-ai` 默认记录态实现。

### 方式二：物理移除 Maven 依赖（最小化交付包体积）

若交付客户完全不需要某项能力（例如内网项目不需要支付与社交登录）：
1. 从 `bootfather-server/pom.xml` 中删除对应的 `bootfather-module-*` `<dependency>`；
2. 如彻底不再编译该模块，可同步从根 `pom.xml` `<modules>` 移除；
3. 执行 `mvn clean package` 即可零报错编译打包，核心底座对任意插件均无编译期反向依赖。

---

## 3. 国产信创数据库部署指南（达梦 DM8 / 人大金仓 KingbaseES）

BootFather 在 `bootfather-core-framework` 的 `DatabaseDialectDetector` 与 `DatabaseVendor` 中原生内置了 `DM8` 与 `KINGBASE` 方言识别，并在 `docs/sql/` 提供了与 MySQL/PostgreSQL 同构的 **50 张全量 `bf_*` 幂等建表与种子初始化脚本**：

- **达梦 DM8 全量初始化脚本**：`docs/sql/dm8/bootfather-dm8-init.sql`
- **人大金仓 KingbaseES V8/V9 全量初始化脚本**：`docs/sql/kingbase/bootfather-kingbase-init.sql`
- **参考对照（MySQL 8 / PostgreSQL 17 全量脚本）**：`docs/sql/mysql/bootfather-mysql-full.sql`、`docs/sql/postgresql/bootfather-pg-full.sql`

### 3.1 达梦 DM8 部署步骤

1. **推荐实例初始化参数**：
   - 初始化实例时推荐启用 `LENGTH_IN_CHAR=1`（按字符计算 `VARCHAR2` 长度，避免 UTF-8 中文截断）与 `CASE_SENSITIVE=0`（不区分大小写，与标准小写表名/列名天然对齐）；
   - 自 `v1.0.3` 起，`bf_wf_task` 已将审批意见物理列标准化为 `decision_comment`（对外 REST 字段仍保持 `comment`），彻底消除 DM8 `COMMENT` 保留字冲突，**无需任何 `dm.ini` 特殊配置即可开箱零报错运行**。
2. **执行全量幂等初始化 SQL**：
   - 使用达梦管理工具（DM Management Tool）或 `disql` 执行 `docs/sql/dm8/bootfather-dm8-init.sql`（内置 `CREATE TABLE/INDEX IF NOT EXISTS` 与 `MERGE INTO` 幂等种子，支持重复安全执行）。
3. **引入官方 JDBC 驱动并配置数据源**：
   - 在企业私有 Maven 仓库引入达梦官方驱动（如 `com.dameng:DmJdbcDriver18`）；
   - 创建 `application-dm8.yml`（并禁用内置 mysql/pg Flyway 自动脚本，改为由 DBA 审校执行信创脚本）：

```yaml
spring:
  datasource:
    driver-class-name: dm.jdbc.driver.DmDriver
    url: jdbc:dm://${BF_DM_HOST:127.0.0.1}:${BF_DM_PORT:5236}/${BF_DB_NAME:BOOTFATHER}?compatibleMode=mysql&zeroDateTimeBehavior=convertToNull
    username: ${BF_DM_USER:SYSDBA}
    password: ${BF_DM_PASSWORD}
  flyway:
    enabled: false
```

4. **运行时行为核对**：
   - `DatabaseDialectDetector` 检测到 `:dm:` 后自动切换为 `DatabaseVendor.DM8`（MyBatis-Plus 启用 `DbType.DM` 分页方言）；
   - RAG 向量存储自动路由至 `JDBC_COSINE` 引擎，使用 `CLOB` 字段 `embedding_json` 落库归一化向量，无需额外安装向量扩展。

### 3.2 人大金仓 KingbaseES V8 / V9 部署步骤

1. **数据库兼容模式**：推荐使用 **PostgreSQL 兼容模式**（默认模式，**无需安装 `pgvector` 扩展**）。
2. **执行全量幂等初始化 SQL**：
   - 使用 `ksql` 或 KStudio 执行 `docs/sql/kingbase/bootfather-kingbase-init.sql`（内置 `IF NOT EXISTS` 与 `ON CONFLICT DO NOTHING` 幂等种子）。
3. **引入官方 JDBC 驱动并配置数据源**：
   - 在企业私有仓库引入人大金仓官方驱动（如 `cn.com.kingbase:kingbase8`）；
   - 创建 `application-kingbase.yml`：

```yaml
spring:
  datasource:
    driver-class-name: com.kingbase8.Driver
    url: jdbc:kingbase8://${BF_KB_HOST:127.0.0.1}:${BF_KB_PORT:54321}/${BF_DB_NAME:bootfather}
    username: ${BF_KB_USER:system}
    password: ${BF_KB_PASSWORD}
  flyway:
    enabled: false
```

4. **运行时行为核对**：
   - `DatabaseDialectDetector` 检测到 `:kingbase` 后自动切换为 `DatabaseVendor.KINGBASE`（MyBatis-Plus 启用 `DbType.KINGBASE_ES` 分页方言）；
   - RAG 向量引擎自动路由至 `JDBC_COSINE`，基于 `TEXT` 字段 `embedding_json` 执行权限预过滤余弦相似度召回。

> 如需企业级深度信创认证报告、麒麟/统信 OS 离线容器交付包或 OceanBase/GaussDB 专项适配，请参阅 [https://bootfather.com/enterprise](https://bootfather.com/enterprise)。
