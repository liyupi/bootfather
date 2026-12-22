package com.bootfather.core.ai.rag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.rag.domain.RagKnowledgeBaseEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 权限感知知识库 Mapper（{@code bf_rag_knowledge_base}）。
 */
@Mapper
public interface RagKnowledgeBaseMapper extends BaseMapper<RagKnowledgeBaseEntity> {
}
