package com.bootfather.core.ai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.agent.domain.AiWorkflowRunEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * Agent 工作流运行实例表 MyBatis-Plus Mapper。
 */
@Mapper
public interface AiWorkflowRunMapper extends BaseMapper<AiWorkflowRunEntity> {
}
