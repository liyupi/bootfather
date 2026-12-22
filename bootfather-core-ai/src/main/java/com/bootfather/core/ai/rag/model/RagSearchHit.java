package com.bootfather.core.ai.rag.model;

/**
 * 已通过 RBAC 权限校验的 RAG 向量召回命中项。
 *
 * @param chunkId         切片主键
 * @param kbId            所属知识库 ID
 * @param documentId      所属文档 ID
 * @param documentTitle   文档标题
 * @param chunkIndex      切片序号（从 0 开始）
 * @param content         切片正文内容
 * @param snippet         切片摘要片段（与 {@code content} 对齐，便于前端引用卡片统一渲染）
 * @param score           综合相关性相似度分值（0.0 ~ 1.0）
 * @param departmentId    所属部门 ID
 * @param visibilityScope 可见性级别编码
 */
public record RagSearchHit(
        Long chunkId,
        Long kbId,
        Long documentId,
        String documentTitle,
        int chunkIndex,
        String content,
        String snippet,
        double score,
        Long departmentId,
        String visibilityScope
) {
    public RagSearchHit(Long chunkId,
                        Long kbId,
                        Long documentId,
                        String documentTitle,
                        int chunkIndex,
                        String content,
                        double score,
                        Long departmentId,
                        String visibilityScope) {
        this(chunkId, kbId, documentId, documentTitle, chunkIndex, content, content, score, departmentId, visibilityScope);
    }
}
