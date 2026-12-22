package com.bootfather.core.ai.mcp.model;

import java.util.List;

/**
 * 受控 MCP Agent 多步循环执行响应。
 *
 * @param finalAnswer   模型综合工具结果给出的最终答复
 * @param stepsExecuted 实际成功执行的工具步数
 * @param traces        每步受控工具调用轨迹列表
 * @param providerCode  最终履约模型提供方编码
 * @param modelName     最终履约模型名称
 */
public record McpAgentRunResponse(
        String finalAnswer,
        int stepsExecuted,
        List<McpStepTrace> traces,
        String providerCode,
        String modelName
) {
}
