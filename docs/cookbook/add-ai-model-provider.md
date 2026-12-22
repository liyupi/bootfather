# Cookbook：在 AI 防腐层新增大模型 Provider 与 WireMock 快照测试

> [返回总览](../../README.md) · [系统架构](../architecture.md) · [AI 网关与 RAG](../ai-gateway-and-rag.md)

得益于 BootFather 的 **AI 防腐层（ACL）+ ArchUnit 硬门禁**，新增任意上游大模型供应商（如 Anthropic Claude、MiniMax、企业私有推理网关等）**完全无需改动 `bootfather-core-ai` 或任何业务模块代码**，所有变更严格收敛在 `bootfather-ai-adapter-springai` 模块内。

---

## 第一步：判断接入路径（OpenAI 兼容 vs 原生专有 SDK）

- **情况 A（上游提供 OpenAI 兼容 `/v1/chat/completions` 协议，最常见）**：
  - 直接在 `SpringAiMultiModelProvider` 的 `OPENAI_COMPATIBLE_TYPES` 与 `SUPPORTED_TYPES` 集合中添加新的类型枚举名（如 `"MINIMAX"`），即可零新增依赖复用 `buildOpenAiModel(...)` 的同步与 SSE 流式能力！
- **情况 B（上游需要独立 Spring AI 模型 SDK，如 `spring-ai-anthropic`）**：
  - 按下方步骤在 `bootfather-ai-adapter-springai` 中接入。

---

## 第二步：仅在 `bootfather-ai-adapter-springai` 中引入依赖

1. 在 `bootfather-ai-adapter-springai/pom.xml` 中添加对应 Spring AI 2.1.0 模型库（由根 `pom.xml` 的 `spring-ai-bom` 统一管控版本，**优先使用纯模型 SDK 而非自动装配 Starter，避免无 API Key 时启动报错**）：

```xml
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-anthropic</artifactId>
</dependency>
```

2. 同步将新增依赖登记至仓库根目录 [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md) 并核验其开源许可证为 Apache-2.0 / MIT。

---

## 第三步：在 `SpringAiMultiModelProvider` 中按需构建模型客户端

编辑 `bootfather-ai-adapter-springai/src/main/java/com/bootfather/ai/adapter/springai/SpringAiMultiModelProvider.java`：

1. 将新类型加入 `SUPPORTED_TYPES`（例如 `"ANTHROPIC"`）；
2. 在 `buildChatModel(LlmCompletionRequest request, boolean streaming)` 的 `switch` 中增加分支：

```java
return switch (type) {
    case "DEEPSEEK" -> buildDeepSeekModel(request);
    case "DASHSCOPE" -> buildDashScopeModel(request, streaming);
    case "OLLAMA" -> buildOllamaModel(request);
    case "ANTHROPIC" -> buildAnthropicModel(request);
    default -> throw new IllegalArgumentException("Unsupported Spring AI providerType: " + type);
};
```

3. 实现 `buildAnthropicModel(LlmCompletionRequest request)` 时务必遵守 **3 条核心纪律**：
   - **动态读取配置**：从 `request.provider()` 读取当前租户解密后的 `baseUrl`、`apiKeyPlain`、`modelName` 与 `timeoutSeconds`，支持多租户动态路由；
   - **显式设置连接/读取超时**：通过 `buildTimeoutRestClientBuilder(timeoutSec)` 防止上游挂死耗尽线程；
   - **关闭底层隐式重试**：传入 `NO_RETRY_TEMPLATE`（`RetryPolicy.withMaxRetries(0)`），把故障降级切换权确定性交回网关层 `AiGatewayService`。

---

## 第四步：编写离线确定性 WireMock 快照回放测试

严禁依赖真实公网 API Key 跑 CI 单测！在 `bootfather-ai-adapter-springai/src/test/java/com/bootfather/ai/adapter/springai/SpringAiMultiModelProviderWireMockTest.java` 中仿照现有 `DEEPSEEK` / `OPENAI_COMPATIBLE` 用例，补充同步 JSON 与 SSE 流式双协议回放测试：

```java
@Test
@DisplayName("NEW_PROVIDER replays WireMock sync JSON and SSE stream deterministically")
void newProviderSyncAndStreamWork() {
    wireMock.stubFor(post(urlEqualTo("/v1/chat/completions"))
            .withHeader("Authorization", equalTo("Bearer sk-test-new-provider"))
            .willReturn(aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("""
                            {
                              "id": "chatcmpl-new-1",
                              "object": "chat.completion",
                              "created": 1735689600,
                              "model": "new-model-pro",
                              "choices": [{
                                "index": 0,
                                "message": { "role": "assistant", "content": "WireMock OK" },
                                "finish_reason": "stop"
                              }],
                              "usage": { "prompt_tokens": 10, "completion_tokens": 4, "total_tokens": 14 }
                            }
                            """)));

    LlmProviderConfig cfg = new LlmProviderConfig(
            99L, "wm-new", "MINIMAX", wireMock.baseUrl() + "/v1",
            "sk-test-new-provider", "new-model-pro", 15);
    LlmCompletionRequest req = new LlmCompletionRequest(
            cfg, List.of(LlmMessage.user("Hello")), 0.3, 128);

    LlmCompletionResponse resp = provider.complete(req);

    assertThat(resp.content()).isEqualTo("WireMock OK");
    assertThat(resp.totalTokens()).isEqualTo(14);
}
```

---

## 第五步：验证防腐层隔离与全量门禁

```bash
# 1. 快速跑通适配器单测与 WireMock 快照回放
mvn -pl bootfather-ai-adapter-springai test

# 2. 运行全量 ArchUnit 架构红线（验证新 SDK 未泄露到任何业务模块）
mvn -pl bootfather-server -Dtest=ArchitectureGuardTest test
```

验收通过后，无需重启即可在管理台 **「AI 治理 ➔ 模型路由管理」** 或 `POST /api/v1/ai/providers` 中新增对应 `providerType` 渠道并设置路由优先级（API Key 将自动以国密 SM4-CBC 加密落库）。
