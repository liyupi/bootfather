# v1.0.3 真实第三方联调、官方最新规范对齐与达梦 DM8 真机引擎实测日志 (`v1.0.3`)

## 1. 本次真实联调与架构加固清单

1. **火山方舟（Volcengine Ark）实机开通与双模验证**：
   - 在火山方舟控制台开通 `Doubao-Seed-2.1-lite`（模型 ID `doubao-seed-2-1-lite-260915`），通过 `BootFather Core` `VOLCENGINE` 渠道完成同步对话（含前置 PII 手机号脱敏 `piiRedactedCount=1`，模型仅见 `[REDACTED_PHONE]`）与真实 SSE 流式增量吐字全链路实测（`fallbackUsed=false`）。
2. **阿里云百炼新版 Managed Agent（AgentStudio）全流程接入与实测**：
   - 对照阿里云百炼最新官方文档，升级 `BailianAppBridgeProvider`（纯 HTTP 契约，零 `com.alibaba.cloud.ai.*` 依赖，严守 AI ACL 防腐红线）：自动识别 `agent_*` / `maas.aliyuncs.com` / `/agentstudio` 端点，依次编排 `GET /environments`（自动发现活动环境）➔ `POST /sessions` ➔ `POST /sessions/{id}/events` ➔ `GET /sessions/{id}/events/stream`（监测到 `session_status=idle|completed|failed|terminated` 立即截止长连接，避免阻塞超时）➔ `POST /sessions/{id}/archive`（自动清理临时会话，支持 `inputs.session_id` 多轮复用）。
   - 在真实百炼托管智能体工作空间完成实机联调通过（`simulated=false`，前置 PII 脱敏 + `turn_usage` + `bf_ai_event_log` 审计落库闭环）。
3. **微信支付 APIv3 纯 JDK 真机 Native 预下单实现与实测**：
   - 升级 `WeChatPayChannelProvider` 与 `PayPluginProperties`：纯 JDK `SHA256withRSA` 构造 `WECHATPAY2-SHA256-RSA2048` 鉴权头、兼容微信支付公钥模式 `Wechatpay-Serial: PUB_KEY_ID_...`、支持 `AEAD_AES_256_GCM` 回调密文解密、`POST /v3/pay/transactions/native` 真实预下单、`closeOrder` 关单与原路退款，未配密钥时平滑降级离线仿真。
   - 在真实直连商户号下零侵入发起 ¥0.01 3 分钟自动过期 Native 预下单，实测返回真实 `weixin://wxpay/bizpayurl?pr=...`（`simulated=false`），未对线上商户平台做任何改动。
4. **钉钉 OAuth2 v1.0 & 飞书 OAuth2 v2/v1 官方协议升级与实测**：
   - 升级 `DingTalkSocialAuthProvider`（`POST /v1.0/oauth2/userAccessToken` + `GET /v1.0/contact/users/me` + `verifyAppCredentials`）与 `FeishuSocialAuthProvider`（`POST /open-apis/authen/v2/oauth/token` + `GET /open-apis/authen/v1/user_info` + `verifyAppCredentials`），补充 WireMock 全流程单测，并在独立未发布测试应用上实测真实公网令牌换取与授权链接生成通过。
5. **Dify 最新官方 API 规范加固与多轮对话实测**：
   - 对照 `docs.dify.ai` 最新规范增强 `DifyWorkflowBridgeProvider`：透传 `inputs.conversation_id` 支持多轮会话记忆、从 `message_end` 与阻塞响应提取 `metadata.usage` 及 `retriever_resources`、正确抛出 SSE `event: error` 异常、忽略 `event: ping` 心跳帧，并在 Dify Cloud 实机完成两轮暗号记忆对话与成本元数据提取验证。
6. **达梦 DM8 真机引擎实测与 2 项真实生产级问题根治**：
   - 在 x86_64 Linux 环境拉起官方达梦 DM8 真机容器（`DM Database Server 64 V8`）并挂载 `com.dameng:DmJdbcDriver18:8.1.3.140` 启动完整 `bootfather-server --spring.profiles.active=dm8`。
   - **真实捕获并根治的问题 1（保留字 `COMMENT` 冲突）**：DM8 不仅在 `CREATE TABLE bf_wf_task` 拒绝未转义 `comment` 列，且当 Java 字段名为 `comment` 时 MyBatis-Plus 生成的 `decision_comment AS comment` 别名同样会被 DM8 拒绝。统一通过 Flyway `V9__xinchuang_safe_wf_task_column.sql`（MySQL + PostgreSQL 双库同步）、4 套 `docs/sql/` 全量脚本与 `WfTaskEntity.decisionComment` 根治（对外 REST 视图 `WfTaskView` 仍兼容 `comment` 字段），彻底免除修改 `dm.ini` 的运维负担。
   - **真实捕获并根治的问题 2（商业驱动外挂 `-Dloader.path`）**：在 `bootfather-server/pom.xml` 的 `spring-boot-maven-plugin` 启用 `<layout>ZIP</layout>`（`PropertiesLauncher`），确保文档承诺的 `-Dloader.path=/opt/drivers/dm8|kingbase` 开箱即用。
   - **真机实测结果**：`bootfather-dm8-init.sql` 在真实 DM8 连续执行 2 遍均 0 报错（42/42 表齐全），完整 `bootfather-server` 自动识别 `DatabaseVendor.DM8 (nativePgVector=false)`，实测登录、分页查询、AI 提供方、多租户、RAG (`JDBC_COSINE`)、支付下单与审批流实例创建/任务查询/审批通过全链路 HTTP 200 且日志 0 报错。
   - **人大金仓 KingbaseES 说明**：已实测官方 `V8R6` Linux x86_64 镜像 `initdb` 成功及更新后 `bootfather-kingbase-init.sql`（42 表含 `decision_comment`）在 PG 严格模式连续两次幂等 0 报错；因电科金仓官网（`kingbase.com.cn/download.html`）的免费开发版 365 天授权文件 `license.dat` 与 V9R1C10 Docker 镜像受图形验证码保护，遵循合规红线未绕过验证，待人工下载匹配 `license.dat` 后即可一键启动真机校验。

## 2. 全量门禁验收结果

- `./scripts/verify-all.sh`（全量 6 道防回归门禁）：全部通过（0 Checkstyle 违规、0 ArchUnit 违规、Core-8 可逆编译、MySQL 8 + PostgreSQL 17 双库集成与 WireMock 全绿、前端 `pnpm typecheck && pnpm build` 通过）。
