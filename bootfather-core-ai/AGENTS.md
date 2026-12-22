# bootfather-core-ai/AGENTS.md — AI 治理核心模块局域铁律

> 本文件遵循 DeepSeek Harness 模块局域守则模式，适用于对 `bootfather-core-ai`（AI 网关、安全护栏、权限感知 RAG、双向受控 MCP、Agent 工作流编排）的一切修改。

## 1. 零 Spring AI 依赖红线（ArchUnit 强制拦截）

- 本模块**严禁出现任何** `import org.springframework.ai.*` 或 `import com.alibaba.cloud.ai.*`。
- 本模块只定义与编排**纯 Java 领域契约（Capability Seams）**：
  - `com.bootfather.core.ai.seam.LlmChatProvider`（多模型对话）
  - `com.bootfather.core.ai.guard.AiGuardInterceptor`（安全护栏瀑布流）
  - `com.bootfather.core.ai.rag.seam.EmbeddingProvider`（向量化，默认零密钥 256 维 `DeterministicHashEmbeddingProvider`）
  - `com.bootfather.core.ai.rag.seam.VectorStoreSeam`（权限感知向量存储，由 `RoutingVectorStoreSeam` 按方言自动切换）
  - `com.bootfather.core.ai.mcp.seam.HighRiskToolApprovalSeam`（高危工具人工审批，默认 `DefaultHighRiskToolApprovalSeam`）
  - `com.bootfather.core.ai.agent.seam.AgentGraphEngineSeam`（状态图执行引擎，由适配器层实现）
- 任何模型 SDK 适配或图引擎桥接必须放到 `bootfather-ai-adapter-springai/`。

## 2. 安全护栏瀑布流顺序铁律（Guard Waterfall）

`AiGuardInterceptor` 按 `order()` 严格升序执行，**严禁打乱以下三层顺序或绕过护栏直接调用 `LlmChatProvider`**：

1. **`order = 10` — `PromptInjectionGuard`**（Fail-Fast 阻断提示词注入与中英文越狱指令，抛出 `StandardErrorCode.AI_GUARD_BLOCKED`，避免消耗配额或触达上游模型）
2. **`order = 20` — `PiiRedactionGuard`**（按严格顺序 **身份证号 → 银行卡号 → 手机号 → 邮箱** 正则脱敏为 `[REDACTED_*]`，禁止先替换手机号导致 18 位身份证/16–19 位银行卡被误截断）
3. **`order = 30` — `TokenQuotaGuard`**（校验部门专属 + 租户全局 `department_id = 0` 的日/月配额，超限抛 `StandardErrorCode.AI_QUOTA_EXCEEDED` / HTTP 429 `AI0101`）

新增自定义护栏必须实现 `AiGuardInterceptor` 并选择合适的 `order()`，绝不破坏前三道防线的 Fail-Fast 与脱敏前置语义。

## 3. `bf_ai_event_log` 不可篡改审计铁律（`Model-Visible ⟺ Logged`）

- 所有发往模型前后的脱敏输入（`sanitized_input`）、模型输出（`model_output`）、护栏裁决摘要（`guard_summary`）、PII 脱敏次数、Token 用量、降级标记（`fallback_used`）与拦截失败记录，**必须追加写入 `bf_ai_event_log`**。
- **Append-Only 不可篡改**：严禁对外暴露修改或删除 `bf_ai_event_log` 历史记录的接口或服务方法；审计数据仅落企业自有数据库，**严禁向任何外部远端发送遥测**。
- 仅记录脱敏后的 `sanitizedInput`，禁止把未脱敏原始 PII 原文写入外部请求或模型上下文。

## 4. 权限感知 RAG 双层过滤铁律（Defense-in-Depth）

严禁在向量召回后再“事后补过滤”而把越权切片带入 TopK 排序或模型上下文，必须同时保持双层防线：

1. **第一层（SQL 前置裁剪）**：`RagSqlAccessFilterBuilder.build(...)` 使用 `?` 预编译占位符，在 PostgreSQL 原生 `pgvector`（`PgVectorStoreAdapter`）与 MySQL/DM8/Kingbase 内存余弦引擎（`JdbcCosineVectorStoreAdapter`）中，**在相似度排序前即由数据库裁剪跨租户、跨部门、跨角色、非本人私有切片**。
2. **第二层（领域裁决复核）**：`RagAccessEvaluator.canAccess(...)` 严格遵循 **Fail-Closed（默认拒绝）** 矩阵，覆盖租户隔离（含禁止同租户 `SUPER_ADMIN` 跨租户越权）及 `PUBLIC` / `DEPARTMENT` / `ROLE_RESTRICTED` / `PRIVATE` 四级可见性。
3. **带溯源问答闭环**：`RagService.query(...)` 最终调用必须经由 `AiGatewayService.complete(...)`，确保 RAG 问答同样受护栏保护并写入 `bf_ai_event_log`。

## 5. 双向受控 MCP 与 Agent 熔断铁律

- **强制鉴权**：`McpServerRpcController`（`POST /api/v1/mcp/rpc`）必须保留 `@SaCheckLogin` 并在 `tools/call` 执行逐工具 RBAC 权限码校验；严禁开放匿名 MCP RPC。
- **步数熔断**：`McpService` 强制执行最大工具循环步数上限（`DEFAULT_MAX_STEPS = 5`，区间 `[1, 20]`），超限必须触发熔断错误码 `AI0201`，防止 Agent 死循环耗尽预算。
- **高危工具审批**：标记为高危的 MCP 工具必须经过 `HighRiskToolApprovalSeam` 拦截；不可硬编码依赖 `bootfather-module-workflow`。
- **单测验证**：修改本模块后至少运行 `mvn test -pl bootfather-core-ai` 及根目录 `./scripts/verify-all.sh --quick`。
