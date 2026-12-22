package com.bootfather.module.workflow.model;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审批流程实例展示视图（含关联审批任务明细列表）。
 */
public record WfInstanceView(
        Long id,
        String instanceNo,
        String processCode,
        String title,
        Long applicantId,
        String applicantName,
        String initiatorName,
        String businessType,
        String sourceType,
        boolean aiHitl,
        String businessPayloadJson,
        String payloadJson,
        String status,
        int currentStep,
        LocalDateTime completedAt,
        LocalDateTime createdAt,
        List<WfTaskView> tasks
) {
}
