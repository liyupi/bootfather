package com.bootfather.core.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.domain.AiMessageEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI 对话消息明细 Mapper（{@code bf_ai_message}）。
 */
@Mapper
public interface AiMessageMapper extends BaseMapper<AiMessageEntity> {
}
