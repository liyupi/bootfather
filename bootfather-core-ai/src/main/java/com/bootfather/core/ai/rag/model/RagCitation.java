package com.bootfather.core.ai.rag.model;

/**
 * RAG 溯源问答中的带编号引用来源。
 *
 * @param index           引用编号（从 1 开始，对应回答中的 {@code [1]}、{@code [2]}）
 * @param chunkId         切片主键
 * @param kbId            所属知识库 ID
 * @param documentId      所属文档 ID
 * @param documentTitle   文档标题
 * @param chunkIndex      切片在文档中的序号
 * @param snippet         命中的原文片段
 * @param content         命中的完整切片正文（与 {@code snippet} 对齐）
 * @param score           相似度分值
 * @param departmentId    所属部门 ID
 * @param visibilityScope 可见性级别
 */
public record RagCitation(
        int index,
        Long chunkId,
        Long kbId,
        Long documentId,
        String documentTitle,
        int chunkIndex,
        String snippet,
        String content,
        double score,
        Long departmentId,
        String visibilityScope
) {
    public RagCitation(int index,
                       Long chunkId,
                       Long kbId,
                       Long documentId,
                       String documentTitle,
                       int chunkIndex,
                       String snippet,
                       double score,
                       Long departmentId,
                       String visibilityScope) {
        this(index, chunkId, kbId, documentId, documentTitle, chunkIndex, snippet, snippet, score, departmentId, visibilityScope);
    }
}
