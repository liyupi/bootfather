package com.bootfather.ai.adapter.springai;

import com.bootfather.core.ai.rag.embedding.VectorMathUtils;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Spring AI {@link EmbeddingModel} 防腐桥接适配器单元测试。
 */
class SpringAiEmbeddingBridgeTest {

    @Test
    @DisplayName("SpringAiEmbeddingBridge adapts Spring AI EmbeddingModel and L2-normalizes output vectors")
    void bridgeDelegatesAndNormalizesVector() {
        EmbeddingModel stubModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                return new EmbeddingResponse(List.of(new Embedding(new float[]{3.0f, 4.0f, 0.0f, 0.0f}, 0)));
            }

            @Override
            public float[] embed(Document document) {
                return new float[]{3.0f, 4.0f, 0.0f, 0.0f};
            }

            @Override
            public float[] embed(String text) {
                return new float[]{3.0f, 4.0f, 0.0f, 0.0f};
            }

            @Override
            public int dimensions() {
                return 4;
            }
        };

        SpringAiEmbeddingBridge bridge = new SpringAiEmbeddingBridge(stubModel);

        assertThat(bridge.providerCode()).isEqualTo("spring-ai-embedding-bridge");
        assertThat(bridge.dimensions()).isEqualTo(4);
        float[] vec = bridge.embed("BootFather RAG");
        assertThat(vec).hasSize(4);
        assertThat(vec[0]).isCloseTo(0.6f, within(1e-5f));
        assertThat(vec[1]).isCloseTo(0.8f, within(1e-5f));
        assertThat(VectorMathUtils.cosineSimilarity(vec, vec)).isCloseTo(1.0, within(1e-5));
    }
}
