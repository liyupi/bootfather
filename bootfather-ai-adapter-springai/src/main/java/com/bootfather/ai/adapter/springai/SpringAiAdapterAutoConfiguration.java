package com.bootfather.ai.adapter.springai;

import com.bootfather.core.ai.agent.seam.AgentGraphEngineSeam;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Spring AI 2.1.x 与 Spring AI Alibaba 2.1.x 防腐适配器自动装配入口。
 */
@AutoConfiguration
public class SpringAiAdapterAutoConfiguration {

    /**
     * 注册多模型防腐适配器并装配统一防 SSRF {@link OutboundUrlGuard}。
     *
     * @param outboundUrlGuardProvider 出站防 SSRF 守卫提供者
     * @return {@link SpringAiMultiModelProvider}
     */
    @Bean
    @ConditionalOnMissingBean
    public SpringAiMultiModelProvider springAiMultiModelProvider(
            ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        OutboundUrlGuard guard = outboundUrlGuardProvider == null
                ? OutboundUrlGuard.strictDefault()
                : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault);
        return new SpringAiMultiModelProvider(guard);
    }

    /**
     * 注册基于真实 Spring AI Alibaba 2.1 {@code StateGraph} 的工作流执行引擎适配器。
     *
     * @return {@link SpringAiAlibabaGraphEngine}
     */
    @Bean
    @ConditionalOnMissingBean(AgentGraphEngineSeam.class)
    public SpringAiAlibabaGraphEngine springAiAlibabaGraphEngine() {
        return new SpringAiAlibabaGraphEngine();
    }

    /**
     * 仅在用户显式开启 {@code bootfather.ai.rag.use-spring-ai-embedding=true} 且容器中存在
     * Spring AI {@link EmbeddingModel} Bean 时启用，否则保持零密钥确定性向量化器生效。
     *
     * @param embeddingModel Spring AI 外部向量模型 Bean
     * @return 桥接后的主 {@link SpringAiEmbeddingBridge}
     */
    @Bean
    @Primary
    @ConditionalOnBean(EmbeddingModel.class)
    @ConditionalOnProperty(prefix = "bootfather.ai.rag", name = "use-spring-ai-embedding", havingValue = "true")
    @ConditionalOnProperty(prefix = "bootfather.ai.rag.embedding", name = "enabled",
            havingValue = "false", matchIfMissing = true)
    public SpringAiEmbeddingBridge springAiEmbeddingBridge(EmbeddingModel embeddingModel) {
        return new SpringAiEmbeddingBridge(embeddingModel);
    }
}
