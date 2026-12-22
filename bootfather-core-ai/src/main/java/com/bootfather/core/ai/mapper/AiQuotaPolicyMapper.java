package com.bootfather.core.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.domain.AiQuotaPolicyEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI Token 配额策略 Mapper（{@code bf_ai_quota_policy}）。
 */
@Mapper
public interface AiQuotaPolicyMapper extends BaseMapper<AiQuotaPolicyEntity> {
}
