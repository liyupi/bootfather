package com.bootfather.core.ai.mcp.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.mcp.domain.AiMcpServerEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 外部 MCP Server 注册表 MyBatis-Plus Mapper。
 */
@Mapper
public interface AiMcpServerMapper extends BaseMapper<AiMcpServerEntity> {
}
