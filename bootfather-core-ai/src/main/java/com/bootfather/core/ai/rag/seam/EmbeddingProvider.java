package com.bootfather.core.ai.rag.seam;

/**
 * 文本向量化（Embedding）纯净能力缝隙（Capability Seam）。
 *
 * <p>默认由零外部密钥、100% 确定性的 {@code DeterministicHashEmbeddingProvider} 实现；
 * 企业生产环境可通过 {@code bootfather-ai-adapter-springai} 无侵入桥接 Spring AI {@code EmbeddingModel}。</p>
 */
public interface EmbeddingProvider {

    /**
     * 返回当前向量化提供方唯一编码。
     *
     * @return 提供方编码
     */
    String providerCode();

    /**
     * 返回输出向量固定维度（与 PostgreSQL {@code vector(N)} 列定义对齐）。
     *
     * @return 向量维度
     */
    int dimensions();

    /**
     * 将输入文本编码为 L2 归一化的稠密浮点向量。
     *
     * @param text 源文本
     * @return 长度为 {@link #dimensions()} 的归一化向量
     */
    float[] embed(String text);
}
