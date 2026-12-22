package com.bootfather.core.ai.rag.store;

import com.bootfather.core.ai.rag.embedding.VectorMathUtils;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.seam.RagRerankerSeam;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 默认零密钥混合检索重排器：结合向量召回名次与词法重叠名次执行倒数排名融合（RRF, Reciprocal Rank Fusion）。
 *
 * <p>公式：{@code rrf = 1 / (60 + vectorRank) + 1 / (60 + lexicalRank)}，并与原始相似度分加权归一化，
 * 显著提升专有名词、错误码与精确中文短语的 TopK 命中率。</p>
 */
@Component
public class HybridRrfLexicalReranker implements RagRerankerSeam {

    public static final String RERANKER_CODE = "hybrid-rrf-lexical";
    private static final double RRF_K = 60.0;

    @Override
    public String rerankerCode() {
        return RERANKER_CODE;
    }

    @Override
    public List<RagSearchHit> rerank(String query, List<RagSearchHit> candidates, int topK) {
        if (candidates == null || candidates.isEmpty() || topK <= 0) {
            return List.of();
        }
        int size = candidates.size();
        // 1. 向量召回名次（输入列表已按向量相似度降序排列）
        Map<Long, Integer> vectorRanks = new HashMap<>(size * 2);
        List<LexicalScored> lexicalList = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            RagSearchHit hit = candidates.get(i);
            vectorRanks.put(hit.chunkId(), i + 1);
            double lex = VectorMathUtils.lexicalOverlapBoost(query, hit.content());
            double titleBoost = VectorMathUtils.lexicalOverlapBoost(query, hit.documentTitle()) * 0.5;
            lexicalList.add(new LexicalScored(hit, lex + titleBoost));
        }

        // 2. 词法相关性独立排序：仅对存在词法命中的候选分配词法名次，无词法命中者不计入词法 RRF 贡献
        lexicalList.sort(Comparator.comparingDouble(LexicalScored::lexicalScore).reversed()
                .thenComparingDouble(ls -> -ls.hit().score()));
        Map<Long, Integer> lexicalRanks = new HashMap<>(size * 2);
        Map<Long, Double> lexicalScores = new HashMap<>(size * 2);
        int lexRankCounter = 1;
        for (LexicalScored item : lexicalList) {
            lexicalScores.put(item.hit().chunkId(), item.lexicalScore());
            if (item.lexicalScore() > 0.0) {
                lexicalRanks.put(item.hit().chunkId(), lexRankCounter++);
            }
        }

        // 3. RRF 融合并归一化到 (0, 1] 区间（与原向量分及词法命中度平滑融合）
        double maxTheoreticalRrf = 2.0 / (RRF_K + 1.0);
        List<RagSearchHit> reranked = new ArrayList<>(size);
        for (RagSearchHit hit : candidates) {
            int vRank = vectorRanks.getOrDefault(hit.chunkId(), size + 1);
            Integer lRank = lexicalRanks.get(hit.chunkId());
            double vectorRrf = 1.0 / (RRF_K + vRank);
            double lexicalRrf = lRank == null ? 0.0 : (1.0 / (RRF_K + lRank));
            double rrfNormalized = Math.min(1.0, (vectorRrf + lexicalRrf) / maxTheoreticalRrf);
            double lexScore = Math.min(1.0, lexicalScores.getOrDefault(hit.chunkId(), 0.0));
            double fusedScore = Math.min(1.0, (0.45 * hit.score()) + (0.40 * rrfNormalized) + (0.15 * lexScore));
            double rounded = Math.round(fusedScore * 10000.0) / 10000.0;
            reranked.add(new RagSearchHit(
                    hit.chunkId(),
                    hit.kbId(),
                    hit.documentId(),
                    hit.documentTitle(),
                    hit.chunkIndex(),
                    hit.content(),
                    rounded,
                    hit.departmentId(),
                    hit.visibilityScope()
            ));
        }

        reranked.sort(Comparator.comparingDouble(RagSearchHit::score).reversed()
                .thenComparingLong(RagSearchHit::chunkId));
        return reranked.size() <= topK ? reranked : reranked.subList(0, topK);
    }

    private record LexicalScored(RagSearchHit hit, double lexicalScore) {
    }
}
