package com.bootfather.core.ai.rag.seam;

import com.bootfather.core.ai.rag.domain.RagChunkEntity;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.auth.model.AuthSubject;
import java.util.List;

/**
 * 权限感知向量存储与检索能力缝隙（Capability Seam）。
 *
 * <p>由 {@code RoutingVectorStoreSeam} 按运行时数据库方言自动路由：
 * PostgreSQL 自动启用原生 {@code pgvector} 余弦距离引擎（{@code PGVECTOR_NATIVE}），
 * MySQL 8 / 达梦 DM8 / 人大金仓 / H2 自动回落至带 SQL 级 RBAC 前置过滤的余弦检索引擎（{@code JDBC_COSINE}）。</p>
 */
public interface VectorStoreSeam {

    /**
     * 返回当前实际生效的向量检索引擎标识（{@code PGVECTOR_NATIVE} 或 {@code JDBC_COSINE}）。
     *
     * @return 引擎标识
     */
    String engineName();

    /**
     * 批量写入或更新文档向量切片。
     *
     * @param chunks 携带归一化向量与冗余权限字段的切片列表
     */
    void upsertChunks(List<RagChunkEntity> chunks);

    /**
     * 按文档 ID 删除（软删除）其下全部向量切片。
     *
     * @param documentId 文档主键
     */
    void deleteByDocumentId(Long documentId);

    /**
     * 按知识库 ID 删除（软删除）其下全部向量切片。
     *
     * @param kbId 知识库主键
     */
    void deleteByKnowledgeBaseId(Long kbId);

    /**
     * 在严格受当前主体 RBAC 权限约束的候选范围内执行 TopK 向量相似度检索。
     *
     * @param subject     当前登录认证主体
     * @param queryVector 归一化查询向量
     * @param rawQuery    原始自然语言查询文本（用于轻量词法重叠排序增强）
     * @param kbIds       可选的知识库 ID 限定列表（为空则检索当前主体有权的全部知识库）
     * @param topK        最大返回条数
     * @return 按相关性降序排列的已授权命中切片列表
     */
    List<RagSearchHit> searchAuthorized(AuthSubject subject,
                                        float[] queryVector,
                                        String rawQuery,
                                        List<Long> kbIds,
                                        int topK);
}
