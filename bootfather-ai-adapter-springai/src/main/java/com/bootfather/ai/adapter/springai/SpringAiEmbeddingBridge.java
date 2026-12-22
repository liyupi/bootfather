package com.bootfather.ai.adapter.springai;

import com.bootfather.core.ai.rag.embedding.VectorMathUtils;
import com.bootfather.core.ai.rag.seam.EmbeddingProvider;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.util.Objects;
import org.springframework.ai.embedding.EmbeddingModel;

/**
 * Spring AI {@link EmbeddingModel} 防腐桥接适配器（可选启用，位于唯一允许导入 {@code org.springframework.ai.*} 的模块）。
 *
 * <p>为何默认不自动激活：在企业尚未配置外部商业 Embedding API Key（如 OpenAI / DashScope / Ollama）时，
 * 底座保持零密钥、零外呼的 {@code DeterministicHashEmbeddingProvider}（256 维）开箱运行；
 * 当配置 {@code bootfather.ai.rag.use-spring-ai-embedding=true} 并注册外部 {@link EmbeddingModel} Bean 后，
 * 本桥接器自动接管 {@link EmbeddingProvider} 能力缝隙，并将输出向量统一执行 L2 归一化。</p>
 */
public class SpringAiEmbeddingBridge implements EmbeddingProvider {

    public static final String PROVIDER_CODE = "spring-ai-embedding-bridge";

    private final EmbeddingModel delegateModel;
    private final int dimensions;

    public SpringAiEmbeddingBridge(EmbeddingModel delegateModel) {
        this.delegateModel = Objects.requireNonNull(delegateModel, "delegateModel must not be null");
        int probed;
        try {
            probed = delegateModel.dimensions();
        } catch (RuntimeException ignored) {
            // 部分远端 EmbeddingModel 在无真实调用时不提前暴露维度，回退至标准 256 维对齐列
            probed = 256;
        }
        this.dimensions = probed > 0 ? probed : 256;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public float[] embed(String text) {
        String safeText = text == null ? "" : text;
        float[] raw = delegateModel.embed(safeText);
        if (raw == null || raw.length == 0) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "Spring AI EmbeddingModel 返回空向量，已拒绝写入损坏的占位向量");
        }
        return VectorMathUtils.l2NormalizeInPlace(raw.clone());
    }
}
