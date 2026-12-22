package com.bootfather.core.ai.seam;

import java.util.function.Consumer;

/**
 * 大模型能力缝隙（Capability Seam）核心接口。
 *
 * <p>为何隔离本接口：使 {@code bootfather-core-ai} 与全部业务模块零耦合任何上游 AI SDK；
 * 具体 Spring AI 2.1 / Spring AI Alibaba 适配实现仅收敛在 {@code bootfather-ai-adapter-springai}，
 * 离线演示实现由 {@code OfflineMockLlmProvider} 提供。</p>
 */
public interface LlmChatProvider {

    /**
     * 判断当前实现是否支持指定的模型提供方类型。
     *
     * @param providerType 提供方类型标识
     * @return 支持返回 {@code true}
     */
    boolean supports(String providerType);

    /**
     * 执行同步阻塞式对话补全。
     *
     * @param request 领域标准补全请求
     * @return 聚合后的标准补全响应
     */
    LlmCompletionResponse complete(LlmCompletionRequest request);

    /**
     * 执行流式对话补全，逐块回调 {@code onChunk} 并在流结束后返回完整汇总响应。
     *
     * @param request 领域标准补全请求
     * @param onChunk 增量块回调消费者
     * @return 流结束后的完整汇总响应（含完整输出与 Token 消耗）
     */
    LlmCompletionResponse stream(LlmCompletionRequest request, Consumer<LlmStreamChunk> onChunk);
}
