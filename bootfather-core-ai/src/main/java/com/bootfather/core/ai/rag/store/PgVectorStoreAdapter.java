package com.bootfather.core.ai.rag.store;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.bootfather.core.ai.rag.domain.RagChunkEntity;
import com.bootfather.core.ai.rag.embedding.VectorMathUtils;
import com.bootfather.core.ai.rag.model.RagAccessEvaluator;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.model.RagVisibilityScope;
import com.bootfather.core.ai.rag.seam.VectorStoreSeam;
import com.bootfather.core.auth.model.AuthSubject;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL 原生 {@code pgvector} 向量存储与余弦检索引擎（{@code engineName = "PGVECTOR_NATIVE"}）。
 *
 * <p>写入时同时落库跨库兼容列 {@code embedding_json} 与原生向量列 {@code embedding (vector(256))}；
 * 检索时在数据库内直接执行“SQL 级 RBAC WHERE 前置过滤 + {@code embedding <=>} 原生余弦距离排序”，
 * 并于召回后叠加 {@link RagAccessEvaluator} 纵深二次校验。</p>
 */
@Component
public class PgVectorStoreAdapter implements VectorStoreSeam {

    public static final String ENGINE_NAME = "PGVECTOR_NATIVE";

    private static final double MIN_COMBINED_WITH_LEXICAL = 0.14;
    private static final double MIN_PURE_COSINE = 0.20;

    private static final String UPSERT_SQL = """
            INSERT INTO bf_rag_chunk (
                id, tenant_id, kb_id, document_id, document_title, chunk_index,
                content, token_count, department_id, visibility_scope, allowed_roles,
                owner_user_id, embedding_json, embedding, deleted, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector, ?, ?)
            ON CONFLICT (id) DO UPDATE SET
                document_title = EXCLUDED.document_title,
                content = EXCLUDED.content,
                token_count = EXCLUDED.token_count,
                department_id = EXCLUDED.department_id,
                visibility_scope = EXCLUDED.visibility_scope,
                allowed_roles = EXCLUDED.allowed_roles,
                owner_user_id = EXCLUDED.owner_user_id,
                embedding_json = EXCLUDED.embedding_json,
                embedding = EXCLUDED.embedding,
                deleted = EXCLUDED.deleted
            """;

    private final JdbcTemplate jdbcTemplate;
    private final RagAccessEvaluator accessEvaluator;

    public PgVectorStoreAdapter(JdbcTemplate jdbcTemplate, RagAccessEvaluator accessEvaluator) {
        this.jdbcTemplate = jdbcTemplate;
        this.accessEvaluator = accessEvaluator;
    }

    @Override
    public String engineName() {
        return ENGINE_NAME;
    }

    @Override
    public void upsertChunks(List<RagChunkEntity> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.batchUpdate(UPSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                RagChunkEntity chunk = chunks.get(i);
                long id = chunk.getId() != null ? chunk.getId() : IdWorker.getId();
                chunk.setId(id);
                String vectorLiteral = resolveVectorLiteral(chunk);
                chunk.setEmbeddingJson(vectorLiteral);
                LocalDateTime createdAt = chunk.getCreatedAt() != null ? chunk.getCreatedAt() : now;
                chunk.setCreatedAt(createdAt);

                ps.setLong(1, id);
                ps.setLong(2, chunk.getTenantId() == null ? 0L : chunk.getTenantId());
                ps.setLong(3, chunk.getKbId());
                ps.setLong(4, chunk.getDocumentId());
                ps.setString(5, chunk.getDocumentTitle() == null ? "" : chunk.getDocumentTitle());
                ps.setInt(6, chunk.getChunkIndex() == null ? 0 : chunk.getChunkIndex());
                ps.setString(7, chunk.getContent() == null ? "" : chunk.getContent());
                ps.setInt(8, chunk.getTokenCount() == null ? 0 : chunk.getTokenCount());
                ps.setLong(9, chunk.getDepartmentId() == null ? 0L : chunk.getDepartmentId());
                ps.setString(10, chunk.getVisibilityScope() == null ? RagVisibilityScope.PRIVATE.name() : chunk.getVisibilityScope());
                ps.setString(11, chunk.getAllowedRoles() == null ? "" : chunk.getAllowedRoles());
                ps.setLong(12, chunk.getOwnerUserId() == null ? 0L : chunk.getOwnerUserId());
                ps.setString(13, vectorLiteral);
                ps.setString(14, vectorLiteral);
                ps.setInt(15, chunk.getDeleted() == null ? 0 : chunk.getDeleted());
                ps.setTimestamp(16, Timestamp.valueOf(createdAt));
            }

            @Override
            public int getBatchSize() {
                return chunks.size();
            }
        });
    }

    @Override
    public void deleteByDocumentId(Long documentId) {
        if (documentId == null) {
            return;
        }
        jdbcTemplate.update("UPDATE bf_rag_chunk SET deleted = 1 WHERE document_id = ? AND deleted = 0", documentId);
    }

    @Override
    public void deleteByKnowledgeBaseId(Long kbId) {
        if (kbId == null) {
            return;
        }
        jdbcTemplate.update("UPDATE bf_rag_chunk SET deleted = 1 WHERE kb_id = ? AND deleted = 0", kbId);
    }

    @Override
    public List<RagSearchHit> searchAuthorized(AuthSubject subject,
                                               float[] queryVector,
                                               String rawQuery,
                                               List<Long> kbIds,
                                               int topK) {
        if (subject == null || queryVector == null || queryVector.length == 0 || topK <= 0) {
            return List.of();
        }
        String queryLiteral = VectorMathUtils.toVectorLiteral(queryVector);
        RagSqlAccessFilterBuilder.SqlFilterClause filter = RagSqlAccessFilterBuilder.build(subject, kbIds, accessEvaluator);
        int candidateLimit = Math.max(topK * 4, 24);

        String sql = "SELECT c.id, c.tenant_id, c.kb_id, c.document_id, c.document_title, c.chunk_index, "
                + "c.content, c.department_id, c.visibility_scope, c.allowed_roles, c.owner_user_id, "
                + "(1.0 - (c.embedding <=> ?::vector)) AS cosine_score, "
                + "kb.tenant_id AS kb_tenant_id, kb.department_id AS kb_department_id, "
                + "kb.visibility_scope AS kb_visibility_scope, kb.allowed_roles AS kb_allowed_roles, "
                + "kb.owner_user_id AS kb_owner_user_id "
                + "FROM bf_rag_chunk c "
                + "INNER JOIN bf_rag_knowledge_base kb "
                + "ON kb.id = c.kb_id AND kb.deleted = 0 AND kb.status = 'ACTIVE' "
                + "WHERE " + filter.whereSql()
                + " AND c.embedding IS NOT NULL AND vector_dims(c.embedding) = ? "
                + "ORDER BY c.embedding <=> ?::vector ASC "
                + "LIMIT ?";

        List<Object> args = new ArrayList<>(filter.params().size() + 4);
        args.add(queryLiteral);
        args.addAll(filter.params());
        args.add(queryVector.length);
        args.add(queryLiteral);
        args.add(candidateLimit);

        List<ScoredRow> candidates = jdbcTemplate.query(sql, (rs, rowNum) -> new ScoredRow(
                rs.getLong("id"),
                rs.getLong("tenant_id"),
                rs.getLong("kb_id"),
                rs.getLong("document_id"),
                rs.getString("document_title"),
                rs.getInt("chunk_index"),
                rs.getString("content"),
                rs.getLong("department_id"),
                rs.getString("visibility_scope"),
                rs.getString("allowed_roles"),
                rs.getLong("owner_user_id"),
                rs.getDouble("cosine_score"),
                rs.getLong("kb_tenant_id"),
                rs.getLong("kb_department_id"),
                rs.getString("kb_visibility_scope"),
                rs.getString("kb_allowed_roles"),
                rs.getLong("kb_owner_user_id")
        ), args.toArray());

        List<RagSearchHit> hits = new ArrayList<>();
        for (ScoredRow row : candidates) {
            // 纵深防御：即使 SQL 已前置裁剪，仍在应用层对知识库级与切片级执行双重确定性 RBAC 复验
            RagVisibilityScope kbScope = RagVisibilityScope.fromStored(row.kbVisibilityScope());
            if (!accessEvaluator.canAccess(
                    subject, row.kbTenantId(), row.kbDepartmentId(), kbScope,
                    row.kbAllowedRoles(), row.kbOwnerUserId())) {
                continue;
            }
            RagVisibilityScope scope = RagVisibilityScope.fromStored(row.visibilityScope());
            if (!accessEvaluator.canAccess(
                    subject, row.tenantId(), row.departmentId(), scope, row.allowedRoles(), row.ownerUserId())) {
                continue;
            }
            double cosine = Double.isFinite(row.cosineScore()) ? row.cosineScore() : 0.0;
            double boost = VectorMathUtils.lexicalOverlapBoost(rawQuery, row.content());
            double combined = Math.min(1.0, Math.max(0.0, cosine) + boost);
            boolean relevant = (boost > 0.0 && combined >= MIN_COMBINED_WITH_LEXICAL) || cosine >= MIN_PURE_COSINE;
            if (!relevant) {
                continue;
            }
            double rounded = Math.round(combined * 10000.0) / 10000.0;
            hits.add(new RagSearchHit(
                    row.chunkId(),
                    row.kbId(),
                    row.documentId(),
                    row.documentTitle(),
                    row.chunkIndex(),
                    row.content(),
                    rounded,
                    row.departmentId(),
                    scope.name()
            ));
        }

        hits.sort(Comparator.comparingDouble(RagSearchHit::score).reversed()
                .thenComparingLong(RagSearchHit::chunkId));
        return hits.size() <= topK ? hits : hits.subList(0, topK);
    }

    private String resolveVectorLiteral(RagChunkEntity chunk) {
        if (chunk.getEmbeddingVector() != null && chunk.getEmbeddingVector().length > 0) {
            return VectorMathUtils.toVectorLiteral(chunk.getEmbeddingVector());
        }
        if (chunk.getEmbeddingJson() != null && !chunk.getEmbeddingJson().isBlank()) {
            return chunk.getEmbeddingJson();
        }
        return VectorMathUtils.toVectorLiteral(VectorMathUtils.l2NormalizeInPlace(new float[256]));
    }

    private record ScoredRow(
            Long chunkId,
            Long tenantId,
            Long kbId,
            Long documentId,
            String documentTitle,
            int chunkIndex,
            String content,
            Long departmentId,
            String visibilityScope,
            String allowedRoles,
            Long ownerUserId,
            double cosineScore,
            Long kbTenantId,
            Long kbDepartmentId,
            String kbVisibilityScope,
            String kbAllowedRoles,
            Long kbOwnerUserId
    ) {
    }
}
