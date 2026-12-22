package com.bootfather.core.ai.mcp.seam;

import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.auth.model.AuthSubject;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 默认高危工具审批缝隙实现（对 SUPER_ADMIN 放行并仅记录审批流水号，待 Stage 8 工作流插件按需替换）。
 */
public class DefaultHighRiskToolApprovalSeam implements HighRiskToolApprovalSeam {

    private static final Logger log = LoggerFactory.getLogger(DefaultHighRiskToolApprovalSeam.class);

    @Override
    public boolean requiresExternalApproval(McpToolDescriptor descriptor, AuthSubject subject, Map<String, Object> args) {
        if (descriptor == null || !descriptor.requireApproval()) {
            return false;
        }
        if (subject != null && Long.valueOf(0L).equals(subject.tenantId())
                && subject.roles() != null && subject.roles().contains("SUPER_ADMIN")) {
            return false;
        }
        // Fail-Closed：未挂载外部工作流插件时，高危工具仅允许平台租户 SUPER_ADMIN 直接执行，非超管一律阻断并生成审计单号
        return true;
    }

    @Override
    public String submitApprovalTicket(McpToolDescriptor descriptor, AuthSubject subject, Map<String, Object> args) {
        String ticketId = "MCP-REC-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String operator = subject == null ? "anonymous" : subject.username();
        String toolName = descriptor == null ? "unknown" : descriptor.name();
        log.info("Recorded high-risk MCP tool audit ticket [{}] tool={} operator={}", ticketId, toolName, operator);
        return ticketId;
    }
}
