package com.bootfather.core.ai.mcp.model;

import java.util.Map;

/**
 * 面向控制台展示的本地 MCP 工具视图（附带当前登录主体是否具备调用权限的 {@code authorized} 标记）。
 *
 * @param name               工具唯一名称
 * @param description        工具业务描述
 * @param requiredPermission 调用所需权限码
 * @param riskLevel          风险等级
 * @param requireApproval    是否需要高危审批
 * @param source             工具来源
 * @param inputSchema        入参 JSON Schema
 * @param authorized         当前登录主体是否具备调用权限
 */
public record McpToolView(
        String name,
        String description,
        String requiredPermission,
        String riskLevel,
        boolean requireApproval,
        String source,
        Map<String, Object> inputSchema,
        boolean authorized
) {
    public static McpToolView from(McpToolDescriptor descriptor, boolean authorized) {
        return new McpToolView(
                descriptor.name(),
                descriptor.description(),
                descriptor.requiredPermission(),
                descriptor.riskLevel(),
                descriptor.requireApproval(),
                descriptor.source(),
                descriptor.inputSchema(),
                authorized
        );
    }
}
