package com.bootfather.core.ai.mcp.model;

import java.util.Map;

/**
 * 受控 MCP 工具元数据描述契约（本地注解扫描工具与远程外部 MCP 工具统一表示）。
 *
 * @param name               工具唯一名称
 * @param description        工具业务描述
 * @param requiredPermission 调用所需权限码
 * @param riskLevel          风险等级（LOW / MEDIUM / HIGH）
 * @param requireApproval    是否需要高危审批
 * @param source             工具来源标识（LOCAL 或 REMOTE:&lt;serverCode&gt;）
 * @param inputSchema        JSON Schema 入参描述
 */
public record McpToolDescriptor(
        String name,
        String description,
        String requiredPermission,
        String riskLevel,
        boolean requireApproval,
        String source,
        Map<String, Object> inputSchema
) {
}
