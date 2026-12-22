package com.bootfather.core.ai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.agent.domain.AiWorkflowDefEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * Agent 工作流定义表 MyBatis-Plus Mapper。
 */
@Mapper
public interface AiWorkflowDefMapper extends BaseMapper<AiWorkflowDefEntity> {
}
