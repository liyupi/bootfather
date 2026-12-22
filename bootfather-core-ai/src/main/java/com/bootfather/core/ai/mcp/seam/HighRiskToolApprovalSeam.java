package com.bootfather.core.ai.mcp.seam;

import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.auth.model.AuthSubject;
import java.util.Map;

/**
 * 高危 MCP 工具审批能力缝隙（Capability Seam）。
 *
 * <p>为何定义为独立 Seam 接口：{@code core-ai} 仅保留默认记录态实现，未来 Stage 8 的
 * {@code bootfather-module-workflow} 可插拔模块可直接覆盖该 Bean 接入完整多级人工审批流，
 * 无需修改 {@code bootfather-core-ai} 任何一行代码。</p>
 */
public interface HighRiskToolApprovalSeam {

    /**
     * 判断本次高危工具调用是否必须阻塞等待外部审批流放行。
     *
     * @param descriptor 工具元数据
     * @param subject    当前认证主体
     * @param args       工具入参
     * @return 若需外部审批阻塞放行返回 {@code true}
     */
    boolean requiresExternalApproval(McpToolDescriptor descriptor, AuthSubject subject, Map<String, Object> args);

    /**
     * 生成高危操作审计/审批工单编号。
     *
     * @param descriptor 工具元数据
     * @param subject    当前认证主体
     * @param args       工具入参
     * @return 唯一工单或备案流水号
     */
    String submitApprovalTicket(McpToolDescriptor descriptor, AuthSubject subject, Map<String, Object> args);
}
