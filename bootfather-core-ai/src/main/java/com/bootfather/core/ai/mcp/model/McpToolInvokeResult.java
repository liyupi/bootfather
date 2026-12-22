package com.bootfather.core.ai.mcp.model;

/**
 * 单次受控 MCP 工具调用结果（附带成功标志、审计事件 ID、耗时与可选审批工单号）。
 *
 * @param toolName         被调用工具名称
 * @param source           来源（LOCAL 或 REMOTE:&lt;serverCode&gt;）
 * @param success          是否执行成功
 * @param output           工具返回结果对象
 * @param latencyMs        执行耗时（毫秒）
 * @param eventLogId       关联的 {@code bf_ai_event_log} 不可篡改审计主键
 * @param approvalTicketId 高危工具记录/审批单号（低风险工具为空字符串）
 * @param errorMessage     可选错误信息（成功时为空）
 */
public record McpToolInvokeResult(
        String toolName,
        String source,
        boolean success,
        Object output,
        long latencyMs,
        Long eventLogId,
        String approvalTicketId,
        String errorMessage
) {
}
