package com.bootfather.core.ai.seam;

import java.util.List;

/**
 * 大模型补全统一入参契约。
 *
 * @param provider    目标模型提供方运行时配置
 * @param messages    按时间升序排列的完整上下文消息列表（已脱敏）
 * @param temperature 采样温度系数（可为空以遵循模型默认值）
 * @param maxTokens   最大输出 Token 限制（可为空以遵循模型默认值）
 */
public record LlmCompletionRequest(
        LlmProviderConfig provider,
        List<LlmMessage> messages,
        Double temperature,
        Integer maxTokens
) {
}
