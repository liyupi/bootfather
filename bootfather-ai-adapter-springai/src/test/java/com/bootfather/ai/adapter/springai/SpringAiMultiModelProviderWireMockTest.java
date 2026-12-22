package com.bootfather.ai.adapter.springai;

import com.bootfather.core.ai.seam.LlmCompletionRequest;
import com.bootfather.core.ai.seam.LlmCompletionResponse;
import com.bootfather.core.ai.seam.LlmMessage;
import com.bootfather.core.ai.seam.LlmProviderConfig;
import com.bootfather.core.ai.seam.LlmStreamChunk;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spring AI 2.1.0 多模型防腐适配器 WireMock 快照回放测试（覆盖 OpenAI 兼容与 DeepSeek 的同步 JSON 与真实 SSE 流式协议）。
 */
class SpringAiMultiModelProviderWireMockTest {

    private WireMockServer wireMock;
    private SpringAiMultiModelProvider provider;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
        provider = new SpringAiMultiModelProvider(OutboundUrlGuard.allowLoopbackForTests());
    }

    @AfterEach
    void tearDown() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @Test
    @DisplayName("OPENAI_COMPATIBLE sync completion replays WireMock JSON response with exact token usage")
    void openAiCompatibleSyncCompletionWorks() {
        wireMock.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .withHeader("Authorization", equalTo("Bearer sk-test-openai-key"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "chatcmpl-wm-1",
                                  "object": "chat.completion",
                                  "created": 1735689600,
                                  "model": "gpt-4o-mini",
                                  "choices": [
                                    {
                                      "index": 0,
                                      "message": {
                                        "role": "assistant",
                                        "content": "Hello from WireMock OpenAI!"
                                      },
                                      "finish_reason": "stop"
                                    }
                                  ],
                                  "usage": {
                                    "prompt_tokens": 18,
                                    "completion_tokens": 9,
                                    "total_tokens": 27
                                  }
                                }
                                """)));

        LlmProviderConfig cfg = new LlmProviderConfig(
                1L, "wm-openai", "OPENAI_COMPATIBLE", wireMock.baseUrl() + "/v1",
                "sk-test-openai-key", "gpt-4o-mini", 15);
        LlmCompletionRequest req = new LlmCompletionRequest(
                cfg, List.of(LlmMessage.system("Be concise"), LlmMessage.user("Ping")), 0.2, 128);

        LlmCompletionResponse resp = provider.complete(req);

        assertThat(resp.content()).isEqualTo("Hello from WireMock OpenAI!");
        assertThat(resp.promptTokens()).isEqualTo(18);
        assertThat(resp.completionTokens()).isEqualTo(9);
        assertThat(resp.totalTokens()).isEqualTo(27);
        assertThat(resp.modelName()).isEqualTo("gpt-4o-mini");
        assertThat(resp.finishReason()).isEqualTo("stop");
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(containing("Ping")));
    }

    @Test
    @DisplayName("OPENAI_COMPATIBLE streaming parses real text/event-stream SSE chunks and usage")
    void openAiCompatibleSseStreamingWorks() {
        String sseBody = """
                data: {"id":"chatcmpl-stream-1","object":"chat.completion.chunk","created":1735689600,"model":"gpt-4o-mini","choices":[{"index":0,"delta":{"role":"assistant","content":"Boot"},"finish_reason":null}]}

                data: {"id":"chatcmpl-stream-1","object":"chat.completion.chunk","created":1735689600,"model":"gpt-4o-mini","choices":[{"index":0,"delta":{"content":"Father "},"finish_reason":null}]}

                data: {"id":"chatcmpl-stream-1","object":"chat.completion.chunk","created":1735689600,"model":"gpt-4o-mini","choices":[{"index":0,"delta":{"content":"SSE OK"},"finish_reason":"stop"}]}

                data: {"id":"chatcmpl-stream-1","object":"chat.completion.chunk","created":1735689600,"model":"gpt-4o-mini","choices":[],"usage":{"prompt_tokens":12,"completion_tokens":6,"total_tokens":18}}

                data: [DONE]

                """;

        wireMock.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(sseBody)));

        LlmProviderConfig cfg = new LlmProviderConfig(
                2L, "wm-openai-stream", "OPENAI_COMPATIBLE", wireMock.baseUrl() + "/v1",
                "sk-test-stream-key", "gpt-4o-mini", 15);
        LlmCompletionRequest req = new LlmCompletionRequest(
                cfg, List.of(LlmMessage.user("Stream test")), 0.5, 128);

        List<LlmStreamChunk> chunks = new ArrayList<>();
        LlmCompletionResponse resp = provider.stream(req, chunks::add);

        assertThat(resp.content()).isEqualTo("BootFather SSE OK");
        assertThat(resp.totalTokens()).isEqualTo(18);
        assertThat(chunks).anyMatch(c -> !c.done() && "Boot".equals(c.delta()));
        assertThat(chunks).anyMatch(c -> !c.done() && "SSE OK".equals(c.delta()));
        assertThat(chunks.get(chunks.size() - 1).done()).isTrue();
    }

    @Test
    @DisplayName("DEEPSEEK provider executes both sync JSON and real SSE streaming via DeepSeekChatModel")
    void deepSeekSyncAndStreamingWork() {
        wireMock.stubFor(post(urlEqualTo("/chat/completions"))
                .withRequestBody(containing("\"stream\":false"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "ds-sync-1",
                                  "object": "chat.completion",
                                  "created": 1735689600,
                                  "model": "deepseek-chat",
                                  "choices": [
                                    {
                                      "index": 0,
                                      "message": {
                                        "role": "assistant",
                                        "content": "DeepSeek sync reply"
                                      },
                                      "finish_reason": "stop"
                                    }
                                  ],
                                  "usage": {
                                    "prompt_tokens": 15,
                                    "completion_tokens": 5,
                                    "total_tokens": 20
                                  }
                                }
                                """)));

        String dsSse = """
                data: {"id":"ds-stream-1","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-chat","choices":[{"index":0,"delta":{"role":"assistant","content":"Deep"},"finish_reason":null}]}

                data: {"id":"ds-stream-1","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-chat","choices":[{"index":0,"delta":{"content":"Seek Stream"},"finish_reason":"stop"}]}

                data: [DONE]

                """;
        wireMock.stubFor(post(urlEqualTo("/chat/completions"))
                .withRequestBody(containing("\"stream\":true"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(dsSse)));

        LlmProviderConfig cfg = new LlmProviderConfig(
                3L, "deepseek-wm", "DEEPSEEK", wireMock.baseUrl(),
                "sk-ds-test-key", "deepseek-chat", 15);

        LlmCompletionResponse syncResp = provider.complete(
                new LlmCompletionRequest(cfg, List.of(LlmMessage.user("Hello DeepSeek")), 0.3, 128));
        assertThat(syncResp.content()).isEqualTo("DeepSeek sync reply");
        assertThat(syncResp.totalTokens()).isEqualTo(20);

        List<LlmStreamChunk> streamChunks = new ArrayList<>();
        LlmCompletionResponse streamResp = provider.stream(
                new LlmCompletionRequest(cfg, List.of(LlmMessage.user("Stream DeepSeek")), 0.3, 128),
                streamChunks::add);
        assertThat(streamResp.content()).isEqualTo("DeepSeek Stream");
        assertThat(streamChunks.get(streamChunks.size() - 1).done()).isTrue();
    }

    @Test
    @DisplayName("Kimi reasoning models normalize custom temperature to 1.0 to avoid Moonshot 400 error")
    void kimiReasoningModelNormalizesTemperatureToOne() {
        wireMock.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .withRequestBody(containing("\"temperature\":1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "chatcmpl-kimi-1",
                                  "object": "chat.completion",
                                  "created": 1735689600,
                                  "model": "kimi-k2.6",
                                  "choices": [
                                    {
                                      "index": 0,
                                      "message": { "role": "assistant", "content": "Kimi OK" },
                                      "finish_reason": "stop"
                                    }
                                  ],
                                  "usage": { "prompt_tokens": 8, "completion_tokens": 2, "total_tokens": 10 }
                                }
                                """)));

        LlmProviderConfig cfg = new LlmProviderConfig(
                9L, "kimi-wm", "KIMI", wireMock.baseUrl() + "/v1",
                "sk-ms-test-key", "kimi-k2.6", 15);
        LlmCompletionResponse resp = provider.complete(
                new LlmCompletionRequest(cfg, List.of(LlmMessage.user("Hi Kimi")), 0.2, 64));
        assertThat(resp.content()).isEqualTo("Kimi OK");

        // Second request with identical provider config reuses cached ChatModel instead of allocating a duplicate entry
        long sizeAfterFirst = provider.cachedModelCount();
        LlmCompletionResponse resp2 = provider.complete(
                new LlmCompletionRequest(cfg, List.of(LlmMessage.user("Hi Kimi again")), 0.2, 32));
        assertThat(resp2.content()).isEqualTo("Kimi OK");
        assertThat(provider.cachedModelCount()).isEqualTo(sizeAfterFirst);
    }

    @Test
    @DisplayName("DeepSeek-R1 extracts native reasoning_content and splits cross-chunk <think> tags cleanly")
    void deepSeekReasoningContentAndThinkTagSplittingWork() {
        // 1. Native DeepSeek-R1 sync & SSE reasoning_content
        wireMock.stubFor(post(urlEqualTo("/chat/completions"))
                .withRequestBody(containing("\"stream\":false"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "id": "ds-r1-sync",
                                  "object": "chat.completion",
                                  "created": 1735689600,
                                  "model": "deepseek-reasoner",
                                  "choices": [
                                    {
                                      "index": 0,
                                      "message": {
                                        "role": "assistant",
                                        "reasoning_content": "先分析租户隔离，再给出结论。",
                                        "content": "推荐使用 PostgreSQL pgvector。"
                                      },
                                      "finish_reason": "stop"
                                    }
                                  ],
                                  "usage": { "prompt_tokens": 12, "completion_tokens": 18, "total_tokens": 30 }
                                }
                                """)));

        String r1Sse = """
                data: {"id":"ds-r1-sse","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-reasoner","choices":[{"index":0,"delta":{"role":"assistant","reasoning_content":"第一步思考；","content":""},"finish_reason":null}]}

                data: {"id":"ds-r1-sse","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-reasoner","choices":[{"index":0,"delta":{"reasoning_content":"第二步验证。","content":""},"finish_reason":null}]}

                data: {"id":"ds-r1-sse","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-reasoner","choices":[{"index":0,"delta":{"content":"最终回答完成"},"finish_reason":"stop"}]}

                data: [DONE]

                """;
        wireMock.stubFor(post(urlEqualTo("/chat/completions"))
                .withRequestBody(containing("\"stream\":true"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(r1Sse)));

        LlmProviderConfig dsCfg = new LlmProviderConfig(
                10L, "deepseek-r1-wm", "DEEPSEEK", wireMock.baseUrl(),
                "sk-ds-r1", "deepseek-reasoner", 15);
        LlmCompletionResponse syncResp = provider.complete(
                new LlmCompletionRequest(dsCfg, List.of(LlmMessage.user("选型建议")), 0.2, 256));
        assertThat(syncResp.reasoningContent()).isEqualTo("先分析租户隔离，再给出结论。");
        assertThat(syncResp.content()).isEqualTo("推荐使用 PostgreSQL pgvector。");

        List<LlmStreamChunk> dsChunks = new ArrayList<>();
        LlmCompletionResponse streamResp = provider.stream(
                new LlmCompletionRequest(dsCfg, List.of(LlmMessage.user("流式推理")), 0.2, 256),
                dsChunks::add);
        assertThat(streamResp.reasoningContent()).isEqualTo("第一步思考；第二步验证。");
        assertThat(streamResp.content()).isEqualTo("最终回答完成");
        assertThat(dsChunks).anyMatch(c -> "第一步思考；".equals(c.reasoningDelta()));
        assertThat(dsChunks).anyMatch(c -> "第二步验证。".equals(c.reasoningDelta()));
        assertThat(dsChunks).anyMatch(c -> "最终回答完成".equals(c.delta()));

        // 2. OpenAI-compatible SSE with <think>...</think> split across chunk boundaries
        String thinkSse = """
                data: {"id":"think-1","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-r1-distill","choices":[{"index":0,"delta":{"role":"assistant","content":"<thi"},"finish_reason":null}]}

                data: {"id":"think-1","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-r1-distill","choices":[{"index":0,"delta":{"content":"nk>内部推理链</th"},"finish_reason":null}]}

                data: {"id":"think-1","object":"chat.completion.chunk","created":1735689600,"model":"deepseek-r1-distill","choices":[{"index":0,"delta":{"content":"ink>最终可见结论"},"finish_reason":"stop"}]}

                data: [DONE]

                """;
        wireMock.stubFor(post(urlEqualTo("/v1/chat/completions"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(thinkSse)));

        LlmProviderConfig compatCfg = new LlmProviderConfig(
                11L, "r1-compat-wm", "OPENAI_COMPATIBLE", wireMock.baseUrl() + "/v1",
                "sk-compat", "deepseek-r1-distill", 15);
        List<LlmStreamChunk> thinkChunks = new ArrayList<>();
        LlmCompletionResponse thinkResp = provider.stream(
                new LlmCompletionRequest(compatCfg, List.of(LlmMessage.user("解析 think")), 0.2, 256),
                thinkChunks::add);
        assertThat(thinkResp.reasoningContent()).isEqualTo("内部推理链");
        assertThat(thinkResp.content()).isEqualTo("最终可见结论");
        String joinedReasoning = thinkChunks.stream()
                .filter(c -> c.reasoningDelta() != null)
                .map(LlmStreamChunk::reasoningDelta)
                .reduce("", String::concat);
        assertThat(joinedReasoning).isEqualTo("内部推理链");
    }

    @Test
    @DisplayName("Default strict OutboundUrlGuard blocks cloud metadata & loopback custom provider baseUrl")
    void strictOutboundGuardBlocksSsrfProviderBaseUrls() {
        SpringAiMultiModelProvider strictProvider = new SpringAiMultiModelProvider();

        LlmProviderConfig imdsCfg = new LlmProviderConfig(
                90L, "ssrf-imds", "OPENAI_COMPATIBLE", "http://169.254.169.254/latest/meta-data",
                "sk-ssrf", "gpt-4o-mini", 10);
        assertThatThrownBy(() -> strictProvider.complete(
                new LlmCompletionRequest(imdsCfg, List.of(LlmMessage.user("hi")), 0.2, 16)))
                .isInstanceOf(BootFatherException.class);

        LlmProviderConfig loopbackCfg = new LlmProviderConfig(
                91L, "ssrf-loopback", "OPENAI_COMPATIBLE", wireMock.baseUrl() + "/v1",
                "sk-ssrf", "gpt-4o-mini", 10);
        assertThatThrownBy(() -> strictProvider.complete(
                new LlmCompletionRequest(loopbackCfg, List.of(LlmMessage.user("hi")), 0.2, 16)))
                .isInstanceOf(BootFatherException.class);
    }
}
