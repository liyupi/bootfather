package com.bootfather.core.ai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.agent.domain.AiWorkflowCheckpointEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * Agent 工作流持久化 Checkpoint 表 MyBatis-Plus Mapper。
 */
@Mapper
public interface AiWorkflowCheckpointMapper extends BaseMapper<AiWorkflowCheckpointEntity> {
}
