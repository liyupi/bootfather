package com.bootfather.module.workflow.model;

import java.time.LocalDateTime;

/**
 * 审批任务明细展示视图（含多级审批步骤序号 {@code stepOrder} 与节点名称 {@code stepName}/{@code nodeName}）。
 */
public record WfTaskView(
        Long id,
        Long instanceId,
        int stepOrder,
        String stepName,
        String nodeName,
        Long assigneeId,
        String assigneeName,
        String decision,
        String status,
        String comment,
        LocalDateTime actedAt,
        LocalDateTime createdAt
) {
    public WfTaskView(Long id,
                      Long instanceId,
                      Long assigneeId,
                      String assigneeName,
                      String decision,
                      String status,
                      String comment,
                      LocalDateTime actedAt,
                      LocalDateTime createdAt) {
        this(id, instanceId, 1, "", "", assigneeId, assigneeName, decision, status, comment, actedAt, createdAt);
    }
}
