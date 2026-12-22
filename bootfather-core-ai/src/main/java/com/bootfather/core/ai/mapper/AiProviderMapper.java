package com.bootfather.core.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.domain.AiProviderEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 大模型提供方路由配置 Mapper（{@code bf_ai_provider}）。
 */
@Mapper
public interface AiProviderMapper extends BaseMapper<AiProviderEntity> {
}
