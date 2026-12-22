package com.bootfather.core.ai.rag.seam;

import com.bootfather.core.ai.rag.model.RagSearchHit;
import java.util.List;

/**
 * RAG 混合检索重排能力缝隙（Capability Seam）。
 *
 * <p>默认内置零外部密钥的词法 + 向量倒数排名融合重排器（{@code HybridRrfLexicalReranker}）；
 * 企业生产环境可通过注册 {@code @Primary} Bean 无缝接入 BGE-Reranker / DashScope Rerank / Cohere Rerank 模型。</p>
 */
public interface RagRerankerSeam {

    /**
     * 返回当前生效重排器标识（如 {@code hybrid-rrf-lexical} / {@code dashscope-gte-rerank}）。
     *
     * @return 重排器编码
     */
    String rerankerCode();

    /**
     * 对已通过双层 RBAC 权限过滤的候选切片集合执行相关性重排并截取前 {@code topK} 条。
     *
     * @param query      用户原始查询文本
     * @param candidates 已授权候选命中切片（按向量召回分降序）
     * @param topK       最终返回条数上限
     * @return 重排后的高相关切片列表
     */
    List<RagSearchHit> rerank(String query, List<RagSearchHit> candidates, int topK);
}
