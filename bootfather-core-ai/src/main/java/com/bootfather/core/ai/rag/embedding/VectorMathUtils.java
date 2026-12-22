package com.bootfather.core.ai.rag.embedding;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 向量运算、pgvector/JSON 编解码与轻量词法重叠加权工具类。
 *
 * <p>为何保持固定 {@link Locale#ROOT} 格式化：防止非英语操作系统小数点格式化差异导致 PostgreSQL
 * {@code vector} 字面量解析报错。</p>
 */
public final class VectorMathUtils {

    private static final Pattern ASCII_TOKEN_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{1,}");

    private VectorMathUtils() {
    }

    /**
     * 计算两个等长向量的余弦相似度，结果收敛至 {@code [-1.0, 1.0]}。
     *
     * @param a 向量 A
     * @param b 向量 B
     * @return 余弦相似度
     */
    public static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            double va = a[i];
            double vb = b[i];
            dot += va * vb;
            normA += va * va;
            normB += vb * vb;
        }
        if (normA <= 0.0 || normB <= 0.0) {
            return 0.0;
        }
        double raw = dot / (Math.sqrt(normA) * Math.sqrt(normB));
        return Math.max(-1.0, Math.min(1.0, raw));
    }

    /**
     * 对浮点向量执行原地 L2 归一化；若范数为 0 则设为单位基向量 {@code [1, 0, ...]}，
     * 避免 PostgreSQL {@code pgvector} 余弦距离 {@code <=>} 产生 {@code NaN}。
     *
     * @param vector 目标向量
     * @return 归一化后的同一数组引用
     */
    public static float[] l2NormalizeInPlace(float[] vector) {
        if (vector == null || vector.length == 0) {
            return vector;
        }
        double sumSq = 0.0;
        for (float v : vector) {
            sumSq += (double) v * (double) v;
        }
        if (sumSq <= 1e-12) {
            vector[0] = 1.0f;
            return vector;
        }
        double invNorm = 1.0 / Math.sqrt(sumSq);
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] * invNorm);
        }
        return vector;
    }

    /**
     * 将向量编码为紧凑 JSON 数组与 PostgreSQL {@code vector} 通用字面量（如 {@code [0.123456,-0.045678]}）。
     *
     * @param vector 浮点向量
     * @return 标准括号数组文本
     */
    public static String toVectorLiteral(float[] vector) {
        if (vector == null || vector.length == 0) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder(vector.length * 10 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            float val = Float.isFinite(vector[i]) ? vector[i] : 0.0f;
            if (Math.abs(val) < 1e-7f) {
                sb.append('0');
            } else {
                sb.append(String.format(Locale.ROOT, "%.6f", val));
            }
        }
        sb.append(']');
        return sb.toString();
    }

    /**
     * 从 {@code embedding_json} 快速解析浮点向量数组（零额外反射开销）。
     *
     * @param jsonArray 括号分隔的浮点数组文本
     * @return 浮点数组
     */
    public static float[] parseVectorLiteral(String jsonArray) {
        if (jsonArray == null || jsonArray.isBlank()) {
            return new float[0];
        }
        String trimmed = jsonArray.trim();
        if (trimmed.startsWith("[")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.endsWith("]")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isBlank()) {
            return new float[0];
        }
        String[] parts = trimmed.split(",");
        float[] result = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                result[i] = Float.parseFloat(parts[i].trim());
            } catch (NumberFormatException ignored) {
                result[i] = 0.0f;
            }
        }
        return result;
    }

    /**
     * 计算轻量词法重叠加分（范围 {@code [0.0, 0.20]}），强化中英文关键词、单号与代码标识的精确命中排序。
     *
     * @param rawQuery 用户原始检索词
     * @param content  候选切片正文
     * @return 轻量词法重叠增益
     */
    public static double lexicalOverlapBoost(String rawQuery, String content) {
        if (rawQuery == null || rawQuery.isBlank() || content == null || content.isBlank()) {
            return 0.0;
        }
        String qLower = rawQuery.trim().toLowerCase(Locale.ROOT);
        String cLower = content.toLowerCase(Locale.ROOT);
        if (qLower.length() >= 3 && cLower.contains(qLower)) {
            return 0.20;
        }

        Set<String> queryTerms = extractQueryTerms(qLower);
        if (queryTerms.isEmpty()) {
            return 0.0;
        }
        int matched = 0;
        for (String term : queryTerms) {
            if (cLower.contains(term)) {
                matched++;
            }
        }
        double ratio = (double) matched / queryTerms.size();
        return Math.min(0.18, ratio * 0.18);
    }

    private static Set<String> extractQueryTerms(String lowerText) {
        Set<String> terms = new LinkedHashSet<>();
        Matcher matcher = ASCII_TOKEN_PATTERN.matcher(lowerText);
        while (matcher.find()) {
            String token = matcher.group();
            terms.add(token);
            if (token.contains("-") || token.contains("_")) {
                for (String part : token.split("[-_]+")) {
                    if (part.length() >= 2) {
                        terms.add(part);
                    }
                }
            }
        }
        StringBuilder cjkRun = new StringBuilder();
        for (int i = 0; i < lowerText.length(); i++) {
            char ch = lowerText.charAt(i);
            if (isCjk(ch)) {
                cjkRun.append(ch);
            } else {
                appendCjkBigrams(cjkRun, terms);
                cjkRun.setLength(0);
            }
        }
        appendCjkBigrams(cjkRun, terms);
        return terms;
    }

    private static void appendCjkBigrams(StringBuilder run, Set<String> sink) {
        if (run.length() == 1) {
            sink.add(run.toString());
            return;
        }
        for (int i = 0; i + 1 < run.length(); i++) {
            sink.add(run.substring(i, i + 2));
        }
    }

    /**
     * 判断字符是否属于中日韩统一表意文字区间。
     *
     * @param ch 目标字符
     * @return 是否为 CJK 字符
     */
    public static boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }
}
