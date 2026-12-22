package com.bootfather.core.ai.seam;

/**
 * 运行时模型提供方调用配置快照（明文密钥仅存于请求期内存，严禁落日志或回传前端）。
 *
 * @param id             提供方主键
 * @param providerCode   唯一提供方编码（如 {@code deepseek-chat}、{@code offline-mock}）
 * @param providerType   适配类型（{@code OFFLINE_MOCK} / {@code OPENAI_COMPATIBLE} / {@code DEEPSEEK} /
 *                       {@code DASHSCOPE} / {@code VOLCENGINE} / {@code ZHIPU} / {@code KIMI} / {@code OLLAMA}）
 * @param baseUrl        上游模型 API 根地址
 * @param apiKeyPlain    内存中解密后的上游 API Key（未配置或本地模型允许为空串）
 * @param modelName      本次调用实际使用的模型名称
 * @param timeoutSeconds 单次调用超时秒数
 */
public record LlmProviderConfig(
        Long id,
        String providerCode,
        String providerType,
        String baseUrl,
        String apiKeyPlain,
        String modelName,
        int timeoutSeconds
) {

    /**
     * 基于当前提供方配置派生覆盖模型名的新配置快照。
     *
     * @param overrideModelName 覆盖模型名（为空时保留原模型名）
     * @return 新配置快照
     */
    public LlmProviderConfig withModelName(String overrideModelName) {
        if (overrideModelName == null || overrideModelName.isBlank()) {
            return this;
        }
        return new LlmProviderConfig(id, providerCode, providerType, baseUrl, apiKeyPlain,
                overrideModelName.trim(), timeoutSeconds);
    }
}
