# bootfather-ai-adapter-springai/AGENTS.md — Spring AI 防腐适配层局域铁律

> 本文件遵循 DeepSeek Harness 模块局域守则模式，适用于对 `bootfather-ai-adapter-springai` 的一切维护、模型接入与上游框架升级。

## 1. 全仓唯一 AI 防腐层边界（Sole ACL Module）

- 本模块（包路径 `com.bootfather.ai.adapter.springai..`）是全仓库**唯一被 ArchUnit 允许**导入 `org.springframework.ai.*` 与 `com.alibaba.cloud.ai.*` 的模块。
- 本模块只负责实现 `bootfather-core-ai` 暴露的纯 Java 能力缝隙：
  - `SpringAiMultiModelProvider` → 实现 `LlmChatProvider`（支持 `OPENAI_COMPATIBLE` / `VOLCENGINE` / `ZHIPU` / `KIMI` / `DEEPSEEK` / `DASHSCOPE` / `OLLAMA` 同步与 SSE 流式）
  - `SpringAiAlibabaGraphEngine` → 实现 `AgentGraphEngineSeam`（桥接真实 Spring AI Alibaba 2.1 `StateGraph` / `CompiledGraph`）
  - `SpringAiEmbeddingBridge` → 可选实现 `EmbeddingProvider`（桥接 Spring AI `EmbeddingModel`）
- **严禁泄漏上游类型**：本模块对外公开的方法与 Bean 签名，绝不能将 Spring AI 类型暴露给其他模块。

## 2. 真实 API 必须经 `javap` 核验（严禁凭记忆臆造签名）

Spring AI `2.1.x` 与 Spring AI Alibaba `2.1.x` 的 Builder 与包路径相比 1.0.x 存在大量破坏性变更。修改或升级任何 SDK 调用前，**必须先对本地 Maven 仓库 JAR 运行 `javap` 验证真实签名**：

```bash
# 示例：核验 OpenAiChatOptions / DashScopeApi / StateGraph 真实方法签名
javap -cp "$(mvn -q -pl bootfather-ai-adapter-springai dependency:build-classpath -Dmdep.outputFile=/dev/stdout)" \
  org.springframework.ai.openai.OpenAiChatOptions\$Builder \
  com.alibaba.cloud.ai.dashscope.api.DashScopeApi\$Builder \
  com.alibaba.cloud.ai.graph.StateGraph
```

已核验的 2.1.x 关键基线（升级时重点回归）：
- **RetryTemplate 来源**：使用 Spring Framework 7 / Boot 4 原生 `org.springframework.core.retry.RetryTemplate(RetryPolicy.withMaxRetries(0))`，统一关闭底层 SDK 隐式重试，把主备降级确定性交回 `AiGatewayService`。
- **OpenAI 兼容**：`OpenAiChatOptions.builder().baseUrl(...).apiKey(...).model(...).timeout(...).maxRetries(0).streamUsage(true)` + `OpenAiChatModel.builder().options(...).build()`。
- **DeepSeek / DashScope / Ollama**：分别通过 `DeepSeekApi.builder()`、`DashScopeApi.builder().streamRequestTimeout(...)`（流式需设置 `DashScopeChatOptions.builder().incrementalOutput(true)`）、`OllamaApi.builder()`（Token 上限方法为 `numPredict(...)`）按单次请求构建。
- **Alibaba Graph**：使用 `StateGraph` + `CompileConfig` + `CompiledGraph.invoke(inputs, RunnableConfig)` + `OverAllState` + `ReplaceStrategy`。

## 3. 零密钥开箱启动铁律（Zero-Key Boot）

- **严禁引入** `spring-ai-starter-model-*` 或 `spring-ai-alibaba-starter-dashscope` 等会自动创建强制要求 `API_KEY` Bean 的 Starter！本模块只引入纯 SDK 制品（`spring-ai-openai` / `spring-ai-deepseek` / `spring-ai-ollama` / `spring-ai-alibaba-dashscope` / `spring-ai-alibaba-graph-core`）。
- 模型客户端必须按单次请求的 `LlmProviderConfig`（多租户动态 `baseUrl` + 解密后 `apiKey`）动态构造，确保系统在未配置任何外部 API Key 时仍能 100% 正常启动并降级至 `OfflineMockLlmProvider`。
- `SpringAiEmbeddingBridge` 必须保持 `@ConditionalOnBean(EmbeddingModel.class)` + `@ConditionalOnProperty(prefix = "bootfather.ai.rag", name = "use-spring-ai-embedding", havingValue = "true")`，默认零密钥使用 256 维确定性向量化器。
- **传递依赖防污染**：`pom.xml` 中 `spring-ai-alibaba-graph-core` 必须持续排除 `org.redisson:redisson`、`ojdbc11`、`mongodb-driver-sync`，防止降级父 POM 锁定的 Redisson `4.8.0`。

## 4. 离线确定性 WireMock 契约测试铁律

- 任何模型协议适配、SSE 解析、Token 用量提取或图引擎状态流转的改动，**必须同步补充或更新离线确定性测试**，严禁依赖公网或真实商业 API Key：
  - `SpringAiMultiModelProviderWireMockTest`（OpenAI 兼容 + DeepSeek 同步 JSON 与真实 `text/event-stream` SSE 回放）
  - `SpringAiAlibabaGraphEngineTest`（真实 `StateGraph` 正常执行、断点暂停、无重复恢复）
  - `SpringAiEmbeddingBridgeTest`（L2 归一化与维度兜底）
- 改动后至少运行 `mvn test -pl bootfather-ai-adapter-springai` 及根目录 `./scripts/verify-all.sh --quick`。
