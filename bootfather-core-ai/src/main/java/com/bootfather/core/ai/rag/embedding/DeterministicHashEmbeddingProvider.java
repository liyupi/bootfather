package com.bootfather.core.ai.rag.embedding;

import com.bootfather.core.ai.rag.seam.EmbeddingProvider;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 零外部密钥的 256 维确定性特征哈希向量化器（中英双语友好，原生对齐 PostgreSQL {@code vector(256)}）。
 *
 * <p>采用带符号 Weinberger Feature Hashing（64 位 FNV-1a 散列映射到桶位与正负符号），
 * 融合英文/数字完整词元、连字符拆分词元、汉字 2-gram/3-gram 与字母 3-gram，最终执行 L2 单位归一化：
 * <ul>
 *   <li>无外部网络调用、无商业 API Key 门槛、严格满足零静默遥测铁律；</li>
 *   <li>对中英文语义近邻检索与专有编号（如 {@code ALPHA-ARCH-KEY-901}）精确检索均有极佳区分度；</li>
 *   <li>无关文本间因正负符号对称抵消，期望余弦相似度趋近于 0，有效降低伪召回噪声。</li>
 * </ul>
 * </p>
 */
@Component
public class DeterministicHashEmbeddingProvider implements EmbeddingProvider {

    public static final String PROVIDER_CODE = "deterministic-hash-256";
    public static final int DIMENSIONS = 256;

    private static final long FNV_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;
    private static final Pattern WORD_TOKEN_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]*");

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }

    @Override
    public float[] embed(String text) {
        float[] vector = new float[DIMENSIONS];
        if (text == null || text.isBlank()) {
            return VectorMathUtils.l2NormalizeInPlace(vector);
        }
        String normalized = text.trim().toLowerCase(Locale.ROOT);

        // 1. 提取英文/数字词元及连字符子词元（兼顾完整专有代号与子词语义匹配）
        Matcher wordMatcher = WORD_TOKEN_PATTERN.matcher(normalized);
        while (wordMatcher.find()) {
            String token = wordMatcher.group();
            addSignedFeature(vector, "w:" + token, 3.0f);
            if (token.contains("-") || token.contains("_")) {
                for (String sub : token.split("[-_]+")) {
                    if (!sub.isEmpty()) {
                        addSignedFeature(vector, "sw:" + sub, 1.8f);
                    }
                }
            }
            if (token.length() >= 3) {
                for (int i = 0; i + 3 <= token.length(); i++) {
                    addSignedFeature(vector, "g3:" + token.substring(i, i + 3), 0.9f);
                }
            }
        }

        // 2. 提取连续中文字符片段上的 1-gram / 2-gram / 3-gram 特征
        StringBuilder cjkRun = new StringBuilder();
        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            if (VectorMathUtils.isCjk(ch)) {
                cjkRun.append(ch);
            } else if (!cjkRun.isEmpty()) {
                addCjkNgrams(vector, cjkRun);
                cjkRun.setLength(0);
            }
        }
        if (!cjkRun.isEmpty()) {
            addCjkNgrams(vector, cjkRun);
        }

        return VectorMathUtils.l2NormalizeInPlace(vector);
    }

    private void addCjkNgrams(float[] vector, StringBuilder run) {
        int len = run.length();
        for (int i = 0; i < len; i++) {
            addSignedFeature(vector, "c1:" + run.charAt(i), 0.5f);
            if (i + 2 <= len) {
                addSignedFeature(vector, "c2:" + run.substring(i, i + 2), 1.8f);
            }
            if (i + 3 <= len) {
                addSignedFeature(vector, "c3:" + run.substring(i, i + 3), 2.2f);
            }
        }
    }

    private void addSignedFeature(float[] vector, String feature, float weight) {
        long hash = fnv1a64(feature);
        int bucket = Math.floorMod(hash, DIMENSIONS);
        float sign = ((hash >>> 63) == 0L) ? 1.0f : -1.0f;
        vector[bucket] += sign * weight;
    }

    private long fnv1a64(String input) {
        long hash = FNV_OFFSET_BASIS;
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            hash ^= (b & 0xffL);
            hash *= FNV_PRIME;
        }
        // Final avalanche mix to spread bucket & sign bits uniformly
        hash ^= (hash >>> 33);
        hash *= 0xff51afd7ed558ccdL;
        hash ^= (hash >>> 33);
        return hash;
    }
}
