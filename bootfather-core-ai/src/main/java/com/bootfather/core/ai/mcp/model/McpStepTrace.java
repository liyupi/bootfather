package com.bootfather.core.ai.mcp.model;

import java.util.Map;

/**
 * 受控 MCP Agent 单步工具执行轨迹。
 *
 * @param stepIndex     当前步序号（从 1 开始）
 * @param step          步序号前端兼容别名（同 {@code stepIndex}）
 * @param toolName      调用的 MCP 工具名称
 * @param arguments     传入工具的参数映射
 * @param argumentsJson 序列化后的参数 JSON 文本
 * @param output        工具执行返回结果
 * @param latencyMs     本步耗时（毫秒）
 * @param status        执行状态（SUCCESS / BLOCKED / FAILED）
 */
public record McpStepTrace(
        int stepIndex,
        int step,
        String toolName,
        Map<String, Object> arguments,
        String argumentsJson,
        Object output,
        long latencyMs,
        String status
) {
}
