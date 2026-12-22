package com.bootfather.core.ai.rag.store;

import com.bootfather.core.ai.rag.domain.RagChunkEntity;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.seam.VectorStoreSeam;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import java.util.List;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 双库方言自适应向量存储路由器（{@code @Primary}）。
 *
 * <p>运行时依据 {@link DatabaseDialectDetector} 探测结果自动分发：
 * PostgreSQL 路由至 {@link PgVectorStoreAdapter}（{@code PGVECTOR_NATIVE}），
 * MySQL 8 / DM8 / Kingbase / H2 路由至 {@link JdbcCosineVectorStoreAdapter}（{@code JDBC_COSINE}）。</p>
 */
@Component
@Primary
public class RoutingVectorStoreSeam implements VectorStoreSeam {

    private final DatabaseDialectDetector dialectDetector;
    private final PgVectorStoreAdapter pgVectorAdapter;
    private final JdbcCosineVectorStoreAdapter jdbcCosineAdapter;

    public RoutingVectorStoreSeam(DatabaseDialectDetector dialectDetector,
                                  PgVectorStoreAdapter pgVectorAdapter,
                                  JdbcCosineVectorStoreAdapter jdbcCosineAdapter) {
        this.dialectDetector = dialectDetector;
        this.pgVectorAdapter = pgVectorAdapter;
        this.jdbcCosineAdapter = jdbcCosineAdapter;
    }

    @Override
    public String engineName() {
        return activeDelegate().engineName();
    }

    @Override
    public void upsertChunks(List<RagChunkEntity> chunks) {
        activeDelegate().upsertChunks(chunks);
    }

    @Override
    public void deleteByDocumentId(Long documentId) {
        activeDelegate().deleteByDocumentId(documentId);
    }

    @Override
    public void deleteByKnowledgeBaseId(Long kbId) {
        activeDelegate().deleteByKnowledgeBaseId(kbId);
    }

    @Override
    public List<RagSearchHit> searchAuthorized(AuthSubject subject,
                                               float[] queryVector,
                                               String rawQuery,
                                               List<Long> kbIds,
                                               int topK) {
        return activeDelegate().searchAuthorized(subject, queryVector, rawQuery, kbIds, topK);
    }

    private VectorStoreSeam activeDelegate() {
        return dialectDetector.getActiveVendor().supportsNativePgVector()
                ? pgVectorAdapter : jdbcCosineAdapter;
    }
}
