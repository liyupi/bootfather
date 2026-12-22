package com.bootfather.ai.adapter.springai;

import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.graph.StateGraph;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.openai.OpenAiChatModel;

/**
 * Spring AI 2.1.x 与 Spring AI Alibaba 2.1.x 防腐适配器元数据描述器。
 *
 * <p>本包（{@code com.bootfather.ai.adapter.springai}）是全仓库唯一被 ArchUnit 放行、
 * 允许直接依赖 {@code org.springframework.ai.*} 与 {@code com.alibaba.cloud.ai.*} 的防腐边界。</p>
 */
public final class SpringAiAdapterDescriptor {

    private SpringAiAdapterDescriptor() {
    }

    /**
     * 校验 Spring AI 2.1.x 与 Spring AI Alibaba 2.1.x 核心模型及图编排类已正确解析加载。
     *
     * @return 运行时适配器能力标识
     */
    public static String describeAdapterCapabilities() {
        return String.join("+",
                ChatClient.class.getSimpleName(),
                EmbeddingModel.class.getSimpleName(),
                OpenAiChatModel.class.getSimpleName(),
                DeepSeekChatModel.class.getSimpleName(),
                OllamaChatModel.class.getSimpleName(),
                DashScopeChatModel.class.getSimpleName(),
                StateGraph.class.getSimpleName());
    }
}
