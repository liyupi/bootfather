package com.bootfather.core.ai.rag.store;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.bootfather.core.ai.rag.domain.RagChunkEntity;
import com.bootfather.core.ai.rag.embedding.VectorMathUtils;
import com.bootfather.core.ai.rag.model.RagAccessEvaluator;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.model.RagVisibilityScope;
import com.bootfather.core.ai.rag.seam.VectorStoreSeam;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.persistence.DatabaseDialectDetector;
import com.bootfather.core.framework.persistence.DatabaseVendor;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 跨库兼容 JDBC 余弦向量检索引擎（{@code engineName = "JDBC_COSINE"}，自动服务 MySQL 8 / DM8 / Kingbase / OceanBase / H2）。
 *
 * <p>检索时先由 SQL 级 RBAC WHERE 前置条件严格拉取当前用户有权访问的候选切片，
 * 再经 {@link RagAccessEvaluator} 纵深复验，并在 JVM 内执行余弦相似度 + 轻量词法重叠重排。</p>
 */
@Component
public class JdbcCosineVectorStoreAdapter implements VectorStoreSeam {

    public static final String ENGINE_NAME = "JDBC_COSINE";

    private static final int BATCH_SCAN_SIZE = 2000;
    private static final int MAX_SCAN_BATCHES = 25;
    private static final double MIN_COMBINED_WITH_LEXICAL = 0.14;
    private static final double MIN_PURE_COSINE = 0.20;

    private static final String INSERT_SQL = """
            INSERT INTO bf_rag_chunk (
                id, tenant_id, kb_id, document_id, document_title, chunk_index,
                content, token_count, department_id, visibility_scope, allowed_roles,
                owner_user_id, embedding_json, deleted, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;
    private final RagAccessEvaluator accessEvaluator;
    private final DatabaseDialectDetector dialectDetector;

    public JdbcCosineVectorStoreAdapter(JdbcTemplate jdbcTemplate, RagAccessEvaluator accessEvaluator) {
        this(jdbcTemplate, accessEvaluator, null);
    }

    @Autowired
    public JdbcCosineVectorStoreAdapter(JdbcTemplate jdbcTemplate,
                                        RagAccessEvaluator accessEvaluator,
                                        @Autowired(required = false) DatabaseDialectDetector dialectDetector) {
        this.jdbcTemplate = jdbcTemplate;
        this.accessEvaluator = accessEvaluator;
        this.dialectDetector = dialectDetector;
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
        List<Long> existingIds = new ArrayList<>();
        for (RagChunkEntity chunk : chunks) {
            if (chunk.getId() != null) {
                existingIds.add(chunk.getId());
            } else {
                chunk.setId(IdWorker.getId());
            }
        }
        // 使用跨数据库通用的分批“删旧插新”（每批 <= 500 规避 DM8 / Oracle IN 列表 1000 上限）
        if (!existingIds.isEmpty()) {
            final int deleteBatchSize = 500;
            for (int start = 0; start < existingIds.size(); start += deleteBatchSize) {
                List<Long> subList = existingIds.subList(start, Math.min(start + deleteBatchSize, existingIds.size()));
                StringBuilder placeholders = new StringBuilder();
                for (int i = 0; i < subList.size(); i++) {
                    if (i > 0) {
                        placeholders.append(", ");
                    }
                    placeholders.append('?');
                }
                jdbcTemplate.update("DELETE FROM bf_rag_chunk WHERE id IN (" + placeholders + ")", subList.toArray());
            }
        }

        LocalDateTime now = LocalDateTime.now();
        jdbcTemplate.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                RagChunkEntity chunk = chunks.get(i);
                String vectorLiteral = resolveVectorLiteral(chunk);
                chunk.setEmbeddingJson(vectorLiteral);
                LocalDateTime createdAt = chunk.getCreatedAt() != null ? chunk.getCreatedAt() : now;
                chunk.setCreatedAt(createdAt);

                ps.setLong(1, chunk.getId());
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
                ps.setInt(14, chunk.getDeleted() == null ? 0 : chunk.getDeleted());
                ps.setTimestamp(15, Timestamp.valueOf(createdAt));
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
        RagSqlAccessFilterBuilder.SqlFilterClause filter = RagSqlAccessFilterBuilder.build(subject, kbIds, accessEvaluator);

        // 采用基于主键游标（id < lastId）的分批扫描 + 有界小顶堆，消除原先硬截断 LIMIT 2000 静默丢弃旧切片的问题
        int heapCapacity = Math.max(topK, 1);
        PriorityQueue<RagSearchHit> topHeap = new PriorityQueue<>(
                heapCapacity + 1,
                Comparator.comparingDouble(RagSearchHit::score)
                        .thenComparing(Comparator.comparingLong(RagSearchHit::chunkId).reversed())
        );

        Long cursorLastId = null;
        for (int batch = 0; batch < MAX_SCAN_BATCHES; batch++) {
            StringBuilder sql = new StringBuilder(
                    "SELECT c.id, c.tenant_id, c.kb_id, c.document_id, c.document_title, c.chunk_index, "
                            + "c.content, c.department_id, c.visibility_scope, c.allowed_roles, c.owner_user_id, "
                            + "c.embedding_json, "
                            + "kb.tenant_id AS kb_tenant_id, kb.department_id AS kb_department_id, "
                            + "kb.visibility_scope AS kb_visibility_scope, kb.allowed_roles AS kb_allowed_roles, "
                            + "kb.owner_user_id AS kb_owner_user_id "
                            + "FROM bf_rag_chunk c "
                            + "INNER JOIN bf_rag_knowledge_base kb "
                            + "ON kb.id = c.kb_id AND kb.deleted = 0 AND kb.status = 'ACTIVE' "
                            + "WHERE ");
            sql.append(filter.whereSql());
            List<Object> args = new ArrayList<>(filter.params().size() + 2);
            args.addAll(filter.params());
            if (cursorLastId != null) {
                sql.append(" AND c.id < ?");
                args.add(cursorLastId);
            }
            sql.append(" ORDER BY c.id DESC");
            String finalSql;
            if (isOracleLikeDialect()) {
                finalSql = "SELECT * FROM (" + sql + ") bf_rag_page WHERE ROWNUM <= ?";
            } else {
                sql.append(" LIMIT ?");
                finalSql = sql.toString();
            }
            args.add(BATCH_SCAN_SIZE);

            List<CandidateRow> candidates = jdbcTemplate.query(finalSql, (rs, rowNum) -> new CandidateRow(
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
                    rs.getString("embedding_json"),
                    rs.getLong("kb_tenant_id"),
                    rs.getLong("kb_department_id"),
                    rs.getString("kb_visibility_scope"),
                    rs.getString("kb_allowed_roles"),
                    rs.getLong("kb_owner_user_id")
            ), args.toArray());

            if (candidates.isEmpty()) {
                break;
            }
            for (CandidateRow row : candidates) {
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
                float[] chunkVec = VectorMathUtils.parseVectorLiteral(row.embeddingJson());
                double cosine = VectorMathUtils.cosineSimilarity(queryVector, chunkVec);
                double boost = VectorMathUtils.lexicalOverlapBoost(rawQuery, row.content());
                double combined = Math.min(1.0, Math.max(0.0, cosine) + boost);
                boolean relevant = (boost > 0.0 && combined >= MIN_COMBINED_WITH_LEXICAL) || cosine >= MIN_PURE_COSINE;
                if (!relevant) {
                    continue;
                }
                double rounded = Math.round(combined * 10000.0) / 10000.0;
                topHeap.offer(new RagSearchHit(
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
                if (topHeap.size() > heapCapacity) {
                    topHeap.poll();
                }
            }
            if (candidates.size() < BATCH_SCAN_SIZE) {
                break;
            }
            cursorLastId = candidates.get(candidates.size() - 1).chunkId();
        }

        List<RagSearchHit> hits = new ArrayList<>(topHeap);
        hits.sort(Comparator.comparingDouble(RagSearchHit::score).reversed()
                .thenComparingLong(RagSearchHit::chunkId));
        return hits.size() <= topK ? hits : hits.subList(0, topK);
    }

    private boolean isOracleLikeDialect() {
        return dialectDetector != null && dialectDetector.getActiveVendor() == DatabaseVendor.DM8;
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

    private record CandidateRow(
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
            String embeddingJson,
            Long kbTenantId,
            Long kbDepartmentId,
            String kbVisibilityScope,
            String kbAllowedRoles,
            Long kbOwnerUserId
    ) {
    }
}
