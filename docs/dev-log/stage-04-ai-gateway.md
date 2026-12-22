# Stage 4 开发与验收日志：AI 防腐层、多模型网关、Guard 护栏与事件流审计 (`v0.4.0-ai-gateway`)

## 1. 本阶段核心架构与设计决策

1. **AI 防腐层（ACL）与 ArchUnit 硬隔离落地**：
   - `bootfather-core-ai` 定义纯净领域契约（`LlmChatProvider`、`LlmCompletionRequest/Response`、`LlmStreamChunk`、`AiGuardInterceptor`），**0 导入** `org.springframework.ai.*` 与 `com.alibaba.cloud.ai.*`（ArchUnit 强制校验）。
   - `bootfather-ai-adapter-springai` 作为唯一防腐适配器，通过 `javap` 实测核验 Spring AI 2.1.0 + Spring AI Alibaba 2.1.0.1 真实 API（如 Spring AI 2.1.0 中 `OpenAiChatModel` 底层迁移至官方 `com.openai:openai-java` SDK 并结合 Spring Framework 7 `org.springframework.core.retry.RetryTemplate`），完整封装 DeepSeek、通义百炼（DashScope）、火山方舟/智谱/OpenAI 兼容接口及内网 Ollama 的同步与流式调用。
2. **Guard 拦截瀑布流（Pre-Execute ➔ Execute ➔ Post-Execute）**：
   - **PromptInjectionGuard（Order 10）**：阻断中英文 Prompt 注入与系统提示词探测攻击（HTTP 400 `AI0100`）。
   - **PiiRedactionGuard（Order 20）**：在发往任何上游模型之前，强制脱敏手机号、18 位身份证号、银行卡号与邮箱，确保原始 PII 绝不出内网。
   - **TokenQuotaGuard（Order 30）**：实时核验部门级/租户级日与月配额（超限返回 HTTP 429 `AI0101`）。
   - **自动 Fallback 与不可变事件流（`Model-Visible ⟺ Logged`）**：主模型返回 503 时按优先级自动切换至备用渠道（如 `offline-mock`），所有脱敏后输入、模型输出、护栏摘要、Token 消耗与延迟以不可变追加记录落库 `bf_ai_event_log` 与 `bf_ai_usage_ledger`，严格零静默外发。
3. **JDK 21 虚拟线程 SSE 流式对话与前端 AI 工作台**：
   - `POST /api/v1/ai/chat/stream` 在虚拟线程中显式透传 `TenantContext` 与 `TraceContext`，输出标准 `delta` / `meta` / `done` / `error` 事件。
   - 前端交付 AI 对话工作台（XSS 安全 Markdown + 实时流式打字 + PII 脱敏徽章）、模型路由管理台与三联治理中心（事件审计抽屉、配额管理、ECharts 用量统计）。

## 2. 验收命令与实测结果

```bash
# 1. 后端连续两轮全量构建与测试（含 WireMock 离线确定性回放、SSE、PII 脱敏、Fallback、配额与双库 V4 迁移）
mvn clean test
# 结果：BUILD SUCCESS — 0 Checkstyle violations，54/54 tests passed（连续两轮 100% 幂等绿灯）
# - bootfather-core-ai: 10/10 (AiGuardWaterfallTest)
# - bootfather-ai-adapter-springai: 3/3 (SpringAiMultiModelProviderWireMockTest: OpenAI + DeepSeek 同步与 SSE)
# - bootfather-server: 23/23 (含 AiGatewayIntegrationTest 端到端全链验证 + PostgresProfileIntegrationTest V4 + ArchUnit 5/5)

# 2. 前端类型检查与生产构建
cd ui-admin && pnpm typecheck && pnpm build
# 结果：vue-tsc 0 errors，vite 8.4.1 build 427ms 通过（517 项中英双语键 100% 对齐）
```
