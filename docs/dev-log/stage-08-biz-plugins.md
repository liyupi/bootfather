# Stage 8 开发与验收日志：5 大可插拔业务扩展插件与可逆装配验收 (`v0.8.0-biz-plugins`)

## 1. 本阶段核心架构与设计决策

1. **Everything is a Plugin（可插拔、可逆装配，零横向耦合）**：
   - 新增 5 个完全独立的业务插件 Maven 模块：`bootfather-module-ai-bridge`、`bootfather-module-pay`、`bootfather-module-social-sso`、`bootfather-module-chatbi`、`bootfather-module-workflow`。
   - 每个插件的 `@AutoConfiguration` 以及内部全部 `@Component`/`@Service`/`@RestController` 均绑定 `@ConditionalOnProperty(prefix="bootfather.plugins.<name>", name="enabled", havingValue="true", matchIfMissing=true)`，确保即使在 `@SpringBootApplication(scanBasePackages="com.bootfather")` 扫描下关闭开关也能零残余卸载。
   - 收紧 `ArchitectureGuardTest.peerOptionalModulesMustStayDecoupled`（移除 `allowEmptyShould`），ArchUnit 严格校验 5 个平级插件之间 **0 横向依赖**。
2. **五大核心插件亮点**：
   - **`module-ai-bridge`**：无缝纳管企业既有 Dify Workflow、RAGFlow 检索器与阿里云百炼应用，转发前强制叠加 `PiiRedactionGuard` 脱敏并记录 `bf_ai_event_log` 审计，内置 `mock://` 离线联调与 WireMock HTTP 实测。
   - **`module-chatbi`**：基于 JSqlParser 5.4 构建 AST 安全问数门禁（`ChatBiSqlAstValidator`），严格拦截 `UPDATE`/`DELETE`/`DROP`/`INSERT`/堆叠语句/注释注入/`FOR UPDATE`/非授权表（含 JOIN/UNION/子查询/CTE）及敏感列，自动钳制 `LIMIT <= 200` 并输出 ECharts 可视化配置。
   - **`module-pay`**：统一微信支付、支付宝、Stripe 渠道 Seam，支持常量时间 HMAC-SHA256 签名校验、`DistributedLockService` + `bf_pay_webhook_event` 幂等回调去重、退款与对账汇总。
   - **`module-social-sso`**：微信/企微/钉钉/飞书 SSO 授权 Seam 与 Markdown 审批机器人推送。
   - **`module-workflow`**：轻量化会签（`AND_SIGN`）/或签（`OR_SIGN`）/转办/退回审批流，并通过 `@Primary` 实现 `bootfather-core-ai` 预留的 `HighRiskToolApprovalSeam`，打通高危 MCP 工具的人工审批（Human-in-the-Loop）且无任何反向依赖。

## 2. 验收命令与实测结果

```bash
# 1. 可逆卸载验证 A：仅编译 8 个核心底座模块（完全脱离 5 个扩展插件）
mvn -pl bootfather-core-framework,bootfather-core-auth,bootfather-core-tenant,bootfather-core-system,bootfather-core-infra,bootfather-core-ai,bootfather-ai-adapter-springai,bootfather-core-codegen test-compile
# 结果：BUILD SUCCESS（8/8 核心模块零报错）

# 2. 全 15 模块连续两轮完整构建与测试（含 5 插件全关闭可逆测试 PluginsDisabledReversibleTest + ChatBI 28 项 AST 拦截测试 + 双库 V8 迁移）
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，115/115 tests passed（连续两轮 100% 幂等绿灯）

# 3. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 573ms 通过（1550 项中英双语键 100% 对齐）
```
