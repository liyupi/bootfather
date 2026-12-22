package com.bootfather.core.ai.rag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.rag.domain.RagChunkEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 权限感知向量切片 Mapper（{@code bf_rag_chunk}）。
 */
@Mapper
public interface RagChunkMapper extends BaseMapper<RagChunkEntity> {
}
