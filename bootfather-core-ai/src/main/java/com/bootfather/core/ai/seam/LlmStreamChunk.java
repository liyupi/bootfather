package com.bootfather.core.ai.seam;

/**
 * 流式生成增量事件块契约。
 *
 * @param delta            本次增量文本片段（结束块可为空串）
 * @param done             是否为流式结束标志块
 * @param promptTokens     输入 Token 统计（通常在结束块填充，可为空）
 * @param completionTokens 输出 Token 统计（通常在结束块填充，可为空）
 * @param reasoningDelta   可选深度推理思考链增量片段（如 DeepSeek-R1 {@code reasoning_content} 或 {@code <think>}）
 */
public record LlmStreamChunk(
        String delta,
        boolean done,
        Integer promptTokens,
        Integer completionTokens,
        String reasoningDelta
) {
    public LlmStreamChunk(String delta,
                          boolean done,
                          Integer promptTokens,
                          Integer completionTokens) {
        this(delta, done, promptTokens, completionTokens, null);
    }
}
