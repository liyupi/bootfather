package com.bootfather.module.workflow.event;

import java.time.LocalDateTime;
import org.springframework.context.ApplicationEvent;

/**
 * 审批流实例办结事件（当实例进入 {@code APPROVED} 或 {@code REJECTED} 终态时发布）。
 *
 * <p>用于驱动高危 AI MCP 工具 HITL 审批恢复审计及上层业务单据（报销、请假、采购等）状态流转。</p>
 */
public class WorkflowApprovalCompletedEvent extends ApplicationEvent {

    private final Long instanceId;
    private final String instanceNo;
    private final String processCode;
    private final Long applicantId;
    private final Long tenantId;
    private final String businessType;
    private final String status;
    private final String businessPayloadJson;
    private final LocalDateTime completedAt;

    public WorkflowApprovalCompletedEvent(Object source,
                                          Long instanceId,
                                          String instanceNo,
                                          String processCode,
                                          Long applicantId,
                                          String businessType,
                                          String status,
                                          String businessPayloadJson,
                                          LocalDateTime completedAt) {
        this(source, instanceId, instanceNo, processCode, applicantId, null,
                businessType, status, businessPayloadJson, completedAt);
    }

    public WorkflowApprovalCompletedEvent(Object source,
                                          Long instanceId,
                                          String instanceNo,
                                          String processCode,
                                          Long applicantId,
                                          Long tenantId,
                                          String businessType,
                                          String status,
                                          String businessPayloadJson,
                                          LocalDateTime completedAt) {
        super(source);
        this.instanceId = instanceId;
        this.instanceNo = instanceNo;
        this.processCode = processCode;
        this.applicantId = applicantId;
        this.tenantId = tenantId;
        this.businessType = businessType;
        this.status = status;
        this.businessPayloadJson = businessPayloadJson;
        this.completedAt = completedAt;
    }

    public Long getInstanceId() {
        return instanceId;
    }

    public String getInstanceNo() {
        return instanceNo;
    }

    public String getProcessCode() {
        return processCode;
    }

    public Long getApplicantId() {
        return applicantId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public String getBusinessType() {
        return businessType;
    }

    public String getStatus() {
        return status;
    }

    public String getBusinessPayloadJson() {
        return businessPayloadJson;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }
}
