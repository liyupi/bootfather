package com.bootfather.module.workflow.model;

import java.util.List;

/**
 * 新增或更新审批流程定义命令（支持单步 {@code approverUserIds}/{@code approverUserIdsJson} 与多步 {@code nodesJson}）。
 */
public record SaveProcessDefCommand(
        String processCode,
        String processName,
        String approvalMode,
        List<Long> approverUserIds,
        String approverUserIdsJson,
        String nodesJson,
        String description,
        String status,
        String category
) {
    public SaveProcessDefCommand(String processCode,
                                 String processName,
                                 String approvalMode,
                                 List<Long> approverUserIds,
                                 String approverUserIdsJson,
                                 String description,
                                 String status) {
        this(processCode, processName, approvalMode, approverUserIds, approverUserIdsJson,
                null, description, status, null);
    }

    public SaveProcessDefCommand(String processCode,
                                 String processName,
                                 String approvalMode,
                                 List<Long> approverUserIds,
                                 String approverUserIdsJson,
                                 String nodesJson,
                                 String description,
                                 String status) {
        this(processCode, processName, approvalMode, approverUserIds, approverUserIdsJson,
                nodesJson, description, status, null);
    }
}
