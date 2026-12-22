package com.bootfather.core.ai.rag.parse;

import com.bootfather.core.ai.rag.model.TextChunk;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 段落与句边界感知的语义文本切片器。
 *
 * <p>优先保留自然段落与中英文句子完整性，并在相邻切片之间注入可配置字符重叠窗口（默认 500 字符 / 重叠 80 字符），
 * 避免关键上下文在切片边界处被硬截断导致召回漏检。</p>
 */
@Component
public class SemanticTextChunker {

    public static final int DEFAULT_CHUNK_SIZE = 500;
    public static final int DEFAULT_CHUNK_OVERLAP = 80;
    private static final int MIN_CHUNK_SIZE = 64;

    private static final Pattern PARAGRAPH_SPLIT = Pattern.compile("\\n\\s*\\n+");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[。！？!?；;])|(?<=\\.\\s)|\\n");

    /**
     * 使用默认参数（500 字符 / 80 字符重叠）对文本执行语义切片。
     *
     * @param text 待切片纯文本
     * @return 有序切片列表
     */
    public List<TextChunk> chunk(String text) {
        return chunk(text, DEFAULT_CHUNK_SIZE, DEFAULT_CHUNK_OVERLAP);
    }

    /**
     * 使用自定义切片长度与重叠窗口对文本执行语义切片。
     *
     * @param text         待切片纯文本
     * @param chunkSize    单个切片最大字符数（自动约束不低于 64）
     * @param chunkOverlap 相邻切片重叠字符数（自动约束不超过 {@code chunkSize / 2}）
     * @return 有序切片列表
     */
    public List<TextChunk> chunk(String text, int chunkSize, int chunkOverlap) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        int effectiveSize = Math.max(MIN_CHUNK_SIZE, chunkSize);
        int effectiveOverlap = Math.max(0, Math.min(chunkOverlap, effectiveSize / 2));

        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.length() <= effectiveSize) {
            return List.of(new TextChunk(0, normalized, estimateTokenCount(normalized)));
        }

        List<String> units = splitIntoBoundedUnits(normalized, effectiveSize);
        List<TextChunk> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String unit : units) {
            if (unit.isBlank()) {
                continue;
            }
            if (current.isEmpty()) {
                current.append(unit);
                continue;
            }
            int needed = current.length() + 1 + unit.length();
            if (needed <= effectiveSize) {
                current.append('\n').append(unit);
            } else {
                String finalized = current.toString().trim();
                if (!finalized.isEmpty()) {
                    chunks.add(new TextChunk(chunks.size(), finalized, estimateTokenCount(finalized)));
                }
                String overlapPrefix = extractOverlapTail(finalized, effectiveOverlap);
                current.setLength(0);
                if (!overlapPrefix.isEmpty() && overlapPrefix.length() + 1 + unit.length() <= effectiveSize) {
                    current.append(overlapPrefix).append('\n').append(unit);
                } else {
                    current.append(unit);
                }
            }
        }

        String tail = current.toString().trim();
        if (!tail.isEmpty()) {
            chunks.add(new TextChunk(chunks.size(), tail, estimateTokenCount(tail)));
        }
        return chunks;
    }

    private List<String> splitIntoBoundedUnits(String normalized, int maxSize) {
        List<String> units = new ArrayList<>();
        String[] paragraphs = PARAGRAPH_SPLIT.split(normalized);
        for (String paragraph : paragraphs) {
            String trimmedPara = paragraph.trim();
            if (trimmedPara.isEmpty()) {
                continue;
            }
            if (trimmedPara.length() <= maxSize) {
                units.add(trimmedPara);
                continue;
            }
            String[] sentences = SENTENCE_SPLIT.split(trimmedPara);
            for (String sentence : sentences) {
                String trimmedSentence = sentence.trim();
                if (trimmedSentence.isEmpty()) {
                    continue;
                }
                if (trimmedSentence.length() <= maxSize) {
                    units.add(trimmedSentence);
                } else {
                    hardSplitLongUnit(trimmedSentence, maxSize, units);
                }
            }
        }
        return units;
    }

    private void hardSplitLongUnit(String text, int maxSize, List<String> sink) {
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxSize);
            if (end < text.length()) {
                // 尽量回退到空格或标点边界，避免英文单词从中间劈开
                int softBreak = findSoftBreak(text, start, end);
                if (softBreak > start + maxSize / 2) {
                    end = softBreak;
                }
            }
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                sink.add(piece);
            }
            start = end;
        }
    }

    private int findSoftBreak(String text, int start, int end) {
        for (int i = end; i > start; i--) {
            char c = text.charAt(i - 1);
            if (Character.isWhitespace(c) || c == ',' || c == '，' || c == '、' || c == ';' || c == '；') {
                return i;
            }
        }
        return end;
    }

    private String extractOverlapTail(String previousChunk, int overlap) {
        if (overlap <= 0 || previousChunk == null || previousChunk.isEmpty()) {
            return "";
        }
        if (previousChunk.length() <= overlap) {
            return previousChunk;
        }
        int start = previousChunk.length() - overlap;
        // 尽量从紧随其后的空格或换行开始，减少截断半个英文词的概率
        for (int i = start; i < Math.min(previousChunk.length(), start + 16); i++) {
            char c = previousChunk.charAt(i);
            if (Character.isWhitespace(c)) {
                start = i + 1;
                break;
            }
        }
        return start < previousChunk.length() ? previousChunk.substring(start).trim() : "";
    }

    /**
     * 估算中英混排文本的 Token 数量（与 AI 网关配额估算口径保持一致）。
     *
     * @param text 切片文本
     * @return 预估 Token 数
     */
    public int estimateTokenCount(String text) {
        if (text == null || text.isBlank()) {
            return 1;
        }
        return Math.max(1, (text.length() + 1) / 2);
    }
}
