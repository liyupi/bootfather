package com.bootfather.module.workflow.model;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审批流程定义展示视图。
 */
public record WfProcessDefView(
        Long id,
        String processCode,
        String processName,
        String category,
        String approvalMode,
        List<Long> approverUserIds,
        String approverUserIdsJson,
        String nodesJson,
        String description,
        String status,
        boolean enabled,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
