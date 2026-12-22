package com.bootfather.core.ai.rag.model;

/**
 * 语义切片结果值对象。
 *
 * @param index      切片在源文档中的顺序索引（从 0 开始）
 * @param content    切片正文文本
 * @param tokenCount 切片预估 Token 数
 */
public record TextChunk(int index, String content, int tokenCount) {
}
