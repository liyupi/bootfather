package com.bootfather.core.ai.service;

import com.bootfather.core.ai.seam.LlmChatProvider;
import com.bootfather.core.ai.seam.LlmCompletionRequest;
import com.bootfather.core.ai.seam.LlmCompletionResponse;
import com.bootfather.core.ai.seam.LlmMessage;
import com.bootfather.core.ai.seam.LlmStreamChunk;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * 零外呼离线确定性演示模型提供方（{@code providerType = "OFFLINE_MOCK"}）。
 *
 * <p>为何内置离线提供方：保证开发者在尚未配置任何外部商业 API Key 时即可端到端体验多轮对话、
 * SSE 流式输出、PII 脱敏、注入拦截、配额熔断与主备自动降级全链路，且默认满足零外部遥测铁律。</p>
 */
@Component
public class OfflineMockLlmProvider implements LlmChatProvider {

    public static final String PROVIDER_TYPE = "OFFLINE_MOCK";
    private static final int STREAM_CHUNK_SIZE = 12;

    @Override
    public boolean supports(String providerType) {
        return PROVIDER_TYPE.equalsIgnoreCase(providerType);
    }

    @Override
    public LlmCompletionResponse complete(LlmCompletionRequest request) {
        long startNanos = System.nanoTime();
        String reply = buildDeterministicMarkdownReply(request);
        int promptTokens = estimatePromptTokens(request.messages());
        int completionTokens = estimateTextTokens(reply);
        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new LlmCompletionResponse(
                reply,
                promptTokens,
                completionTokens,
                promptTokens + completionTokens,
                request.provider().providerCode(),
                request.provider().modelName(),
                "stop",
                latencyMs
        );
    }

    @Override
    public LlmCompletionResponse stream(LlmCompletionRequest request, Consumer<LlmStreamChunk> onChunk) {
        long startNanos = System.nanoTime();
        String reply = buildDeterministicMarkdownReply(request);
        int promptTokens = estimatePromptTokens(request.messages());
        int completionTokens = estimateTextTokens(reply);

        for (int i = 0; i < reply.length(); i += STREAM_CHUNK_SIZE) {
            int end = Math.min(reply.length(), i + STREAM_CHUNK_SIZE);
            String delta = reply.substring(i, end);
            if (onChunk != null) {
                onChunk.accept(new LlmStreamChunk(delta, false, null, null));
            }
        }
        if (onChunk != null) {
            onChunk.accept(new LlmStreamChunk("", true, promptTokens, completionTokens));
        }

        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new LlmCompletionResponse(
                reply,
                promptTokens,
                completionTokens,
                promptTokens + completionTokens,
                request.provider().providerCode(),
                request.provider().modelName(),
                "stop",
                latencyMs
        );
    }

    private String buildDeterministicMarkdownReply(LlmCompletionRequest request) {
        String latestUserPrompt = "";
        List<LlmMessage> messages = request.messages();
        if (messages != null) {
            for (int i = messages.size() - 1; i >= 0; i--) {
                LlmMessage msg = messages.get(i);
                if (msg != null && "user".equalsIgnoreCase(msg.role()) && msg.content() != null) {
                    latestUserPrompt = msg.content();
                    break;
                }
            }
        }
        return "### BootFather 离线安全演示回复\n\n"
                + "已通过安全护栏接收脱敏输入：\n\n"
                + "> " + latestUserPrompt + "\n\n"
                + "- 路由提供方：`" + request.provider().providerCode() + "`\n"
                + "- 运行模型：`" + request.provider().modelName() + "`\n"
                + "- 通道特性：零外呼离线回显（可直接验证 Guard 脱敏、配额与事件流审计闭环）";
    }

    private int estimatePromptTokens(List<LlmMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return 1;
        }
        int total = 0;
        for (LlmMessage msg : messages) {
            if (msg != null && msg.content() != null) {
                total += estimateTextTokens(msg.content());
            }
        }
        return Math.max(1, total);
    }

    private int estimateTextTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 1;
        }
        return Math.max(1, (text.length() + 1) / 2);
    }
}
