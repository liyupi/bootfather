# REPO_MAP.md — BootFather Core 15 模块全景架构速查图

> **面向冷启动 AI 代理与新成员的单页事实源**（3 分钟建立全局心智模型，禁止凭猜测改代码）。
> 配合阅读：[AGENTS.md](./AGENTS.md) · [PROJECT_STATE.md](./PROJECT_STATE.md) · 模块本地 `AGENTS.md`

---

## 1. 15 个 Maven 模块依赖拓扑图（含 ArchUnit 禁区）

仓库由 **1 个父 POM + 8 个核心底座模块 + 5 个可逆业务插件 + 1 个可执行装配服务 = 15 个 Maven 模块** 组成（另含 `ui-admin/` 前端控制台与 `ai-coding-kit/`）。

```text
                        ┌─────────────────────────────┐
                        │   bootfather-parent (POM)   │  版本与 BOM 单一事实源
                        └──────────────┬──────────────┘
                                       │
┌──────────────────────────────────────┴──────────────────────────────────────┐
│                              8 大核心底座模块（Core-8）                         │
│                                                                             │
│  [1] bootfather-core-framework (无内部依赖：ApiResponse/分页/异常/方言/Redisson) │
│        ▲                                                                    │
│  [2] bootfather-core-auth      (依赖: framework；Sa-Token/RBAC/SM国密/路径防绕过)│
│        ▲                                                                    │
│   ┌────┼──────────────┬───────────────────┬──────────────────────┐          │
│   │    │              │                   │                      │          │
│  [3] tenant       [4] system          [5] infra              [6] core-ai    │
│  (fw,auth)        (fw,auth)           (fw,auth,tenant)       (fw,auth,tenant│
│                                                               零Spring AI!) │
│                                                                  ▲          │
│                                                     ┌────────────┴───────┐  │
│                                              [7] ai-adapter-springai [8] core-codegen
│                                              (fw, core-ai)          (fw,auth,tenant,core-ai)
│                                              ★ 唯一允许 import Spring AI ★
└─────────────────────────────────────────────────────────────────────────────┘
                                       ▲
┌──────────────────────────────────────┴──────────────────────────────────────┐
│              5 大可插拔可逆业务扩展模块（Peer Modules，严禁横向互依）              │
│  [9]  bootfather-module-ai-bridge   (fw, auth, tenant, core-ai)             │
│  [10] bootfather-module-chatbi      (fw, auth, tenant, core-ai)             │
│  [11] bootfather-module-workflow    (fw, auth, tenant, core-ai)             │
│  [12] bootfather-module-pay         (fw, auth, tenant)                      │
│  [13] bootfather-module-social-sso  (fw, auth, tenant)                      │
└──────────────────────────────────────┬──────────────────────────────────────┘
                                       ▼
                     [14] bootfather-server (装配入口 / Flyway / ArchUnit / IT)
```

### 绝对禁止的依赖关系（CI `ArchitectureGuardTest` 硬阻断）

| 禁止规则 | 详情 |
| :--- | :--- |
| **AI ACL 隔离红线** | 除 `bootfather-ai-adapter-springai`（`com.bootfather.ai.adapter.springai..`）外，**任何模块严禁导入** `org.springframework.ai..` 或 `com.alibaba.cloud.ai..` |
| **插件横向解耦** | 5 个 `bootfather-module-*` 插件之间**严禁直接互相依赖**，且核心模块严禁反向依赖可选插件（跨模块联动仅通过 Core-8 的 Capability Seam） |
| **严格分层** | 任何 `..web..` 包或 `*Controller` 类**严禁直接依赖** `..mapper..`（必须经过 Service 层） |
| **Jakarta EE 11 纯净性** | 全仓**严禁导入** `javax.servlet..` 或 `javax.persistence..`（统一使用 `jakarta.*`） |
| **100% 净室原创命名** | **严禁出现** `AjaxResult`、`TableDataInfo`、`LoginBody`、`RuoYiConfig`、`RuoyiApplication` 及含 `ruoyi`/`jeecg`/`yudao`/`vben` 子串的类名或表名 |

---

## 2. 数据库与 Flyway 迁移注册表（50 张 `bf_*` 表）

> **不可变铁律**：`V1..V14` 均已发布并锁定，**严禁修改已有 `V1..V14` 脚本**。
> **下一次迁移版本必须为 `V15__<desc>.sql`**，且**必须同步创建/更新以下全部位置**：
> 1. `bootfather-server/src/main/resources/db/migration/mysql/V15__<desc>.sql`
> 2. `bootfather-server/src/main/resources/db/migration/postgresql/V15__<desc>.sql`（文件名必须与 `mysql/` 100% 一致）
> 3. `docs/sql/mysql/bootfather-mysql-full.sql` & `docs/sql/postgresql/bootfather-pg-full.sql`
> 4. 信创手工初始化脚本：`docs/sql/dm8/bootfather-dm8-init.sql` & `docs/sql/kingbase/bootfather-kingbase-init.sql`（如新增表，同步更新 `XinchuangDialectCompatibilityTest` 断言）

| Flyway 版本 | 归属模块 | 表数量 | 精确表名（全仓共 **50** 张 `bf_*` 表） |
| :---: | :--- | :---: | :--- |
| `V1__init_framework_metadata.sql` | `core-framework` | 1 | `bf_framework_metadata` |
| `V2__init_iam_system.sql` | `core-auth` / `core-system` | 8 | `bf_iam_department`, `bf_iam_role`, `bf_iam_permission`, `bf_iam_user`, `bf_iam_user_role`, `bf_iam_role_permission`, `bf_iam_audit_log`, `bf_iam_login_record` |
| `V3__init_tenant_infra.sql` | `core-tenant` (1) + `core-infra` (7) | 8 | `bf_tenant_account`; `bf_infra_dict_type`, `bf_infra_dict_item`, `bf_infra_param`, `bf_infra_file_record`, `bf_infra_notice`, `bf_infra_job_definition`, `bf_infra_job_execution` |
| `V4__init_ai_gateway.sql` | `core-ai` (Gateway) | 6 | `bf_ai_provider`, `bf_ai_conversation`, `bf_ai_message`, `bf_ai_event_log`, `bf_ai_quota_policy`, `bf_ai_usage_ledger` |
| `V5__init_ai_rag.sql` | `core-ai` (RAG) | 3 | `bf_rag_knowledge_base`, `bf_rag_document`, `bf_rag_chunk` |
| `V6__init_ai_mcp_agent.sql` | `core-ai` (MCP / Agent) | 4 | `bf_ai_mcp_server`, `bf_ai_workflow_def`, `bf_ai_workflow_run`, `bf_ai_workflow_checkpoint` |
| `V7__init_lowcode_codegen.sql` | `core-codegen` | 3 | `bf_lc_form_schema`, `bf_lc_form_submission`, `bf_codegen_blueprint` |
| `V8__init_biz_plugins.sql` | 5 大可选业务插件 | 9 | `bf_bridge_connector` (`ai-bridge`), `bf_pay_order`, `bf_pay_webhook_event` (`pay`), `bf_social_binding` (`social-sso`), `bf_chatbi_datasource_policy`, `bf_chatbi_query_log` (`chatbi`), `bf_wf_process_def`, `bf_wf_instance`, `bf_wf_task` (`workflow`) |
| `V9__xinchuang_safe_wf_task_column.sql` | `module-workflow` | 0（列加固） | 将 `bf_wf_task.comment` 物理列规范化为 `decision_comment`，消除达梦 DM8 `COMMENT` 保留字冲突（REST JSON 仍兼容 `comment`） |
| `V10__add_ops_monitor_menu.sql` | `core-infra` | 0（菜单与权限） | 注册「运维监控与在线会话」菜单（`410..411`）及角色授权（`560`），提供服务器 JVM/虚拟线程/多级缓存与在线会话强退能力 |
| `V11__add_iam_position.sql` | `core-system` | 1 | `bf_iam_position`（岗位管理表、种子岗位 `150..153`、菜单权限 `420..421`、角色授权 `570`） |
| `V12__v1_1_enterprise_hardening.sql` | `core-tenant` / `core-system` / `core-infra` | 6 | `bf_tenant_package`, `bf_iam_role_dept`, `bf_iam_user_position`, `bf_infra_user_message`, `bf_infra_storage_config`, `bf_infra_sensitive_word`（并解锁 PG 动态 `vector` 维度、追加登录 UA/耗时/AI 定价列与权限 `430..435`） |
| `V13__v1_2_enterprise_perfection.sql` | `core-infra` / `module-workflow` / `core-codegen` | 1 | `bf_infra_notify_log`（通知发送审计日志表、多步骤审批 `nodes_json`/`step_order`、表单绑定审批列、`security.captcha.enabled` 运行时热切换参数 `722`） |
| `V14__v1_2_2_hardening_fixes.sql` | `core-infra` / `core-tenant` / `core-ai` | 0（列宽/索引/定价修复） | 拓宽 `bf_infra_file_record.storage_provider` 至 `VARCHAR(80)`；解除 `bf_tenant_package`/`bf_infra_storage_config` 与 `@TableLogic` 的物理唯一键冲突；按 `provider_type` 回填内置 AI 模型默认单价 |
| **下一个版本** | **未来扩展** | — | **`V15__<desc>.sql`**（双库同步 + `docs/sql/{dm8,kingbase,mysql,postgresql}/` 同步） |

---

## 3. 种子数据主键值预留表（Seed ID Reservation — 严禁撞号）

编写 `V15+` 迁移脚本或测试夹具时，**必须从下表“下一可用号段”分配主键**，禁止覆盖或冲突已有种子 ID：

| 实体 / 表名 | 已占用 ID 范围 | 来源迁移 | 下一安全可用号段 |
| :--- | :--- | :--- | :--- |
| 部门 (`bf_iam_department`) | `100..102` | V2 | **`110+`** |
| 岗位 (`bf_iam_position`) | `150..153` | V11 | **`160+`** |
| 角色 (`bf_iam_role`) | `200..202` | V2 | **`210+`** |
| 权限/菜单 (`bf_iam_permission`) | `300..400`, `410..411`, `420..421`, `430..435` | V2–V8, V10–V12 | **`440+`** |
| 用户 (`bf_iam_user`) | `400..402` | V2 | **`410+`** |
| 角色-权限授权 (`bf_iam_role_permission`) | `501..545`, `560`, `570`, `580..587` | V2, V4–V8, V10–V12 | **`590+`** |
| 用户-角色/岗位绑定 (`bf_iam_user_role` / `bf_iam_user_position`) | 角色 `601..603` / 岗位 `650..652` | V2, V12 | **`610+` / `660+`** |
| 基础设施 (`bf_infra_*`) | 字典 `700..714` / 参数 `720..722` / 公告 `730` / 任务 `740` / 存储配置 `750` / 敏感词 `760..762` / 站内信 `770` | V3, V12, V13 | **`780+`** |
| AI 提供方与配额 (`bf_ai_provider` / `bf_ai_quota_policy`) | 提供方 `800..804` / 配额 `810` | V4 | **`820+`** |
| 租户与套餐 (`bf_tenant_account` / `bf_tenant_package`) | 租户 `0`, `1001..1002` / 套餐 `1020..1022` | V3, V12 | **`1010+` / `1030+`** |
| RAG 知识库 (`bf_rag_knowledge_base`) | `7001..7003` | V5 | **`7010+`** |
| Agent 工作流 (`bf_ai_workflow_def`) | `8001` | V6 | **`8010+`** |
| 低代码与代码生成 (`bf_lc_form_schema` / `bf_codegen_blueprint`) | 表单 `9001` / 蓝图 `9101` | V7 | **`9010+` / `9110+`** |
| 业务插件种子 (`bf_bridge_connector` / `bf_chatbi_datasource_policy` / `bf_wf_process_def`) | `9501..9503` / `9601..9604` / `9701..9703`（总区间 `9501..9703`） | V8 | **`9800+`** |
| 框架元数据 (`bf_framework_metadata`) | `100001..100002` | V1 | **`100010+`** |

---

## 4. REST API 路由前缀总览（OpenAPI 3.1.0，173 条路径 / 36 个控制器）

| 路径前缀 | 归属模块 | 控制器 | 鉴权 / 插件开关 |
| :--- | :--- | :--- | :--- |
| `/api/v1/public` | `bootfather-server` | `PlatformMetaController` | 显式公开探针（仅暴露品牌与零遥测元数据） |
| `/api/v1/auth` | `bootfather-core-auth` | `AuthController` | 登录与 SVG 验证码公开，`/me`/`/logout`/`/profile`/`/password` 强鉴权 |
| `/api/v1/system/{users,roles,permissions,departments,positions,audits}` | `bootfather-core-system` | `Iam*Controller` (6 个) | Sa-Token + RBAC + 行级数据权限 + 管理员重置密码 |
| `/api/v1/tenants` & `/api/v1/public/tenants` | `bootfather-core-tenant` | `TenantAccountController`, `TenantPackageController`, `PublicTenantController` | Sa-Token + 平台租户/套餐管理权限（公开列表仅暴露租户编码与名称） |
| `/api/v1/infra/{dicts,params,files,notices,jobs,monitor,messages,storage-configs,sensitive-words}` | `bootfather-core-infra` | `Infra*Controller` (9 个) | Sa-Token + RBAC + SSE 实时公告推送 + 真实 SMTP 邮件 + 站内信 + 动态存储 + DFA 敏感词 |
| `/api/v1/ai` | `bootfather-core-ai` | `AiChatController`, `AiGovernanceController` | Sa-Token + 护栏瀑布流 + 审计落库 |
| `/api/v1/ai/providers` | `bootfather-core-ai` | `AiProviderController` | Sa-Token + AI 提供方配置管理 |
| `/api/v1/ai/mcp` | `bootfather-core-ai` | `McpManageController` | Sa-Token + MCP 远程服务与工具治理 |
| `/api/v1/ai/workflows` | `bootfather-core-ai` | `AgentWorkflowController` | Sa-Token + Agent 状态图编排 |
| `/api/v1/rag` | `bootfather-core-ai` | `RagController` | Sa-Token + 权限感知双层 RBAC 过滤 |
| `/api/v1/mcp` | `bootfather-core-ai` | `McpServerRpcController` (`POST /rpc`) | 强制 `@SaCheckLogin` + 逐工具权限校验 |
| `/api/v1/lowcode/forms` | `bootfather-core-codegen` | `LowCodeFormController` | Sa-Token + RBAC |
| `/api/v1/codegen` | `bootfather-core-codegen` | `CodegenController` | Sa-Token + RBAC |
| `/api/v1/plugins/ai-bridge` | `bootfather-module-ai-bridge` | `AiBridgeController` | `bootfather.plugins.ai-bridge.enabled` |
| `/api/v1/plugins/chatbi` | `bootfather-module-chatbi` | `ChatBiController` | `bootfather.plugins.chatbi.enabled` |
| `/api/v1/plugins/pay` | `bootfather-module-pay` | `PayCenterController` | `bootfather.plugins.pay.enabled` |
| `/api/v1/pay/webhooks` | `bootfather-module-pay` | `PayWebhookController` | 外部回调（HMAC-SHA256 验签 + 幂等）+ `pay.enabled` |
| `/api/v1/plugins/social` & `/api/v1/public/social` | `bootfather-module-social-sso` | `SocialSsoController`, `PublicSocialLoginController` | `bootfather.plugins.social-sso.enabled` |
| `/api/v1/plugins/workflow` | `bootfather-module-workflow` | `ApprovalWorkflowController` | `bootfather.plugins.workflow.enabled` |

---

## 5. 能力缝隙注册表（22 个 Capability Seams）

任何横向扩展、插件替换或三方对接，**必须通过以下 Capability Seams 注入**，严禁直接耦合具体实现类：

| # | Seam 接口 | 所在模块 | 职责与扩展点 |
| :-: | :--- | :--- | :--- |
| 1 | `OperatorContextProvider` | `core-framework` | 解耦框架审计填充与认证层，提供当前操作人上下文 |
| 2 | `MyBatisPlusInterceptorCustomizer` | `core-framework` | 按优先级向 MyBatis-Plus 拦截器链注入多租户/数据权限插件 |
| 3 | `DistributedLockService` | `core-framework` | 分布式锁契约（Redisson 4 实现 + 无 Redis 本地退化实现） |
| 4 | `IdentityDirectorySeam` | `core-auth` | 认证主体验证与部门/角色/权限加载解耦缝隙 |
| 5 | `ObjectStorageProvider` | `core-infra` | 对象存储可插拔契约（Local 本地存储 / MinIO / S3 兼容） |
| 6 | `JobHandlerSeam` | `core-infra` | 分布式定时任务处理器 SPI（按 `handlerCode` 路由） |
| 7 | `NotificationChannelSeam` | `core-infra` | 多通道通知分发缝隙（站内信 / 企微 / 钉钉 / 邮件扩展） |
| 8 | `LlmChatProvider` | `core-ai` | 多模型同步/流式对话防腐契约（由 `SpringAiMultiModelProvider` 与 `OfflineMockLlmProvider` 实现） |
| 9 | `AiGuardInterceptor` | `core-ai` | AI 护栏瀑布流契约（`order()` 升序：10 注入 → 20 PII → 30 配额） |
| 10 | `EmbeddingProvider` | `core-ai` | 向量化契约（默认零密钥 256 维 `DeterministicHashEmbeddingProvider`，可选切换 `SpringAiEmbeddingBridge`） |
| 11 | `VectorStoreSeam` | `core-ai` | 权限感知向量检索契约（`RoutingVectorStoreSeam` 自动按方言路由 `PgVectorStoreAdapter` 或 `JdbcCosineVectorStoreAdapter`） |
| 12 | `HighRiskToolApprovalSeam` | `core-ai` | 高危 MCP 工具人工审批挂钩（默认 `DefaultHighRiskToolApprovalSeam`，由 `module-workflow` 覆盖为真实 HITL 审批） |
| 13 | `AgentGraphEngineSeam` | `core-ai` | Agent 状态图与断点续传引擎契约（由 `SpringAiAlibabaGraphEngine` 桥接真实 `StateGraph`） |
| 14 | `ExternalAiBridgeProvider` | `module-ai-bridge` | 外部 AI 平台纳管契约（Dify / RAGFlow / 通义百炼适配器） |
| 15 | `PaymentChannelProvider` | `module-pay` | 聚合支付通道契约（微信支付 / 支付宝 / Stripe 适配器） |
| 16 | `SocialAuthProvider` | `module-social-sso` | 社交与政企 SSO 登录契约（微信 / 企微 / 钉钉 / 飞书适配器） |
| 17 | `OperationLogRecorder` | `core-framework` | 声明式 `@OperationLog` 审计事件落库缝隙（默认由 `core-system` 写入 `bf_iam_audit_log`，零反向依赖） |
| 18 | `TenantLifecycleSeam` | `core-framework` | 多租户启用/到期强校验、用户席位上限、套餐菜单边界与新租户自动初始化回调缝隙 |
| 19 | `SensitiveWordFilterSeam` | `core-framework` | DFA 敏感词库过滤缝隙（由 `core-infra` 提供实现，驱动 AI `OutputCompliancePostGuard` 与业务表单合规检查） |
| 20 | `RagRerankerSeam` | `core-ai` | 权限感知 RAG 混合检索（Lexical+Vector RRF）重排扩展缝隙（可无侵入接入 BGE/百炼 Rerank） |
| 21 | `RuntimeParamSeam` | `core-framework` | 运行时动态系统参数读取缝隙（由 `InfraParamService` 提供 L1/L2 缓存实现，支撑登录图形验证码免重启热切换） |
| 22 | `FormWorkflowTriggerSeam` | `core-framework` | 动态表单联动审批流解耦缝隙（`module-workflow` 启用时自动建单并返回流程号，关闭时优雅退化） |

---

## 6. 前端管理台结构图（`ui-admin/src/`）

- **全仓 41 个 `.vue` 文件 100% 使用 `<script setup lang="ts">`**（零 Options API，31/31 视图显式 `defineOptions({ name })`），共 **30 条业务路由**（含 `/auth/social/callback`、`/403`、`/404` 及路由级 `meta.permission` 守卫），支持 `<KeepAlive>` 多标签页状态保活、Token 自动续期、公共业务组件库（`DictTag`/`DictSelect`/`FileUpload`/`ImagePreview`/`TableToolbar`/`QrCodeCanvas`/`SidebarMenuItem`/`ErrorBoundary`）、真实 ECharts 首页驾驶舱、慢接口/慢 SQL 性能监控、顶栏多租户切换、`Cmd/Ctrl+K` 快捷搜索与实时 SSE 站内信。
- **中英双语 100% 键对齐铁律**：`src/i18n/locales/zh-CN.ts` 与 `en-US.ts` 保持 100% 叶子键完全一致，增删任何文案必须双语同步。

```text
ui-admin/src/
├── api/          # 按领域拆分的接口封装 (auth, system, infra, ai, rag, mcpAgent, lowcode, plugins)
├── config/       # brand.ts (唯一品牌配置源 BRAND_CONFIG，严禁散落硬编码)
├── directives/   # permission.ts (v-permission 细粒度按钮权限指令)
├── i18n/         # index.ts + locales/{zh-CN.ts, en-US.ts} (100% 键对齐，CI/脚本强制检验)
├── layout/       # AdminLayout.vue (侧边栏/顶栏/租户切换/中英切换/主题切换)
├── router/       # index.ts (30 条路由 + 登录态水合 + 开放重定向防注入 sanitizeRedirectPath)
├── stores/       # auth.ts (登录态/权限集合), app.ts (主题/语言/布局状态)
├── styles/       # main.css (TailwindCSS v4 + 现代极简 Design Tokens)
├── types/        # 与后端 OpenAPI 3.1 对齐的严格 TS 契约 (iam, infra, ai, rag, mcpAgent, lowcode, plugins)
├── utils/        # http.ts (Bearer + X-Tenant-Id + ApiResponse 拦截), markdown.ts (XSS 安全渲染), format.ts, icons.ts
└── views/        # LoginView, OverviewView, SocialCallbackView, error/(2), system/(6), tenant/(1), infra/(6), ai/(6), lowcode/(2), plugins/(5)
```

---

## 7. 十项防回归铁律清单（改代码前必查，改完必跑 `./scripts/verify-all.sh`）

1. **改前定位模块规范**：改动 `core-ai` / `ai-adapter-springai` / `server` / `ui-admin` 前，先读对应子目录下的本地 `AGENTS.md`。
2. **严守 AI ACL 边界**：非 `bootfather-ai-adapter-springai` 模块绝不写 `import org.springframework.ai.*` 或 `com.alibaba.cloud.ai.*`。
3. **不碰 `V1..V14` 历史脚本**：数据库变更只能新增 `V15+` 且**双库 (`mysql/` + `postgresql/`) 同名成对创建**，同步更新 `docs/sql/{dm8,kingbase,mysql,postgresql}/`。
4. **种子 ID 先查表再分配**：对照第 3 节预留表从安全号段起编（如权限 `440+`、角色授权 `590+`），严禁撞号。
5. **插件必须可逆卸载**：新增或修改 `bootfather-module-*` 必须挂 `@ConditionalOnProperty` 且零横向互依，确保关闭开关与 Core-8 编译均零报错。
6. **零遥测与强鉴权不退化**：绝不将 `bootfather.telemetry.enabled` 改为 `true`；绝不绕过 Sa-Token、RAG 双层 RBAC 过滤或 AI 护栏瀑布流。
7. **Spring AI 升级先查 `javap` 再补 WireMock**：绝不凭记忆臆造 Spring AI 2.1 / Spring AI Alibaba 2.1 签名；所有适配改动须配离线 WireMock 契约测试。
8. **前端双语与安全渲染同步**：新增 UI 文案必须同步补齐 `zh-CN.ts` 与 `en-US.ts`；全部 `.vue` 强制 `<script setup lang="ts">`；AI Markdown 必须走 `renderSafeMarkdown()`。
9. **100% 净室原创与精准注释**：零竞品特征命名、零灰产违禁词、零废话注释（只写契约/WHY/踩坑点/领域语义）。
10. **宣称完成前必跑一键门禁**：开发迭代跑 `./scripts/verify-all.sh --quick`，合并或交付前必须跑通全量 `./scripts/verify-all.sh`（全部绿灯退出码 0）。
