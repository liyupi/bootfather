package com.bootfather.core.ai.mcp.model;

import java.util.List;

/**
 * 受控 MCP Agent 多步循环执行请求。
 *
 * @param prompt       用户任务指令
 * @param providerCode 可选模型提供方编码（为空时按优先级自动选主）
 * @param modelName    可选模型名称覆写
 * @param maxSteps     允许的最大工具调用步数上限（默认 5，强约束范围 1..20，超限触发 AI0201 熔断）
 * @param allowedTools 可选工具白名单（为空时使用当前主体可见的本地工具集）
 */
public record McpAgentRunRequest(
        String prompt,
        String providerCode,
        String modelName,
        Integer maxSteps,
        List<String> allowedTools
) {
}
