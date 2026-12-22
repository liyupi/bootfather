package com.bootfather.module.workflow.model;

import java.util.List;

/**
 * 发起审批流程实例命令。
 *
 * @param processCode         目标流程编码
 * @param title               审批单标题
 * @param businessType        业务归属类型（为空默认 {@code GENERAL}；高危 AI 工具固定为 {@code MCP_HIGH_RISK_TOOL}）
 * @param businessPayloadJson 业务上下文 JSON（可选）
 * @param overrideApproverIds 可选临时覆盖审批人 ID 列表（为空时使用流程定义预设审批人）
 */
public record StartApprovalCommand(
        String processCode,
        String title,
        String businessType,
        String businessPayloadJson,
        List<Long> overrideApproverIds
) {
}
