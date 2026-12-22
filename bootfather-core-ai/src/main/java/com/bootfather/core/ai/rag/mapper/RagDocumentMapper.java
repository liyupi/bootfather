package com.bootfather.core.ai.rag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.rag.domain.RagDocumentEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 权限感知知识库文档 Mapper（{@code bf_rag_document}）。
 */
@Mapper
public interface RagDocumentMapper extends BaseMapper<RagDocumentEntity> {
}
