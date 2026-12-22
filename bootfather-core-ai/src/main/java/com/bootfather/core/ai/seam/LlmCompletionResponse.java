package com.bootfather.core.ai.seam;

/**
 * 大模型同步或流式聚合后的统一响应契约。
 *
 * @param content          模型最终完整输出内容
 * @param promptTokens     输入 Token 消耗量
 * @param completionTokens 输出 Token 消耗量
 * @param totalTokens      总 Token 消耗量
 * @param providerCode     实际履约的模型提供方编码
 * @param modelName        实际履约的模型名称
 * @param finishReason     生成结束原因（如 {@code stop} / {@code length}）
 * @param latencyMs        端到端调用耗时（毫秒）
 * @param reasoningContent 可选深度推理思考链文本（如 DeepSeek-R1 {@code reasoning_content} 或 {@code <think>} 内容）
 */
public record LlmCompletionResponse(
        String content,
        int promptTokens,
        int completionTokens,
        int totalTokens,
        String providerCode,
        String modelName,
        String finishReason,
        long latencyMs,
        String reasoningContent
) {
    public LlmCompletionResponse(String content,
                                 int promptTokens,
                                 int completionTokens,
                                 int totalTokens,
                                 String providerCode,
                                 String modelName,
                                 String finishReason,
                                 long latencyMs) {
        this(content, promptTokens, completionTokens, totalTokens,
                providerCode, modelName, finishReason, latencyMs, null);
    }
}
