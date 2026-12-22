package com.bootfather.module.workflow.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
import java.time.LocalDateTime;

/**
 * 审批流程运行实例实体（对应表 {@code bf_wf_instance}）。
 *
 * <p>承载日常办公审批及高危 AI MCP 工具调用（{@code businessType = "MCP_HIGH_RISK_TOOL"}）的
 * 人工介入审批生命周期状态机（{@code PENDING -> APPROVED / REJECTED / RETURNED}）。</p>
 */
@TableName("bf_wf_instance")
public class WfInstanceEntity extends AuditableEntity {

    /** 业务可读审批流水号（例如 {@code WF-20261203-A1B2C3D4}）。 */
    private String instanceNo;

    /** 关联的流程定义编码。 */
    private String processCode;

    /** 审批单标题。 */
    private String title;

    /** 发起人用户主键。 */
    private Long applicantId;

    /** 发起人显示姓名或账号。 */
    private String applicantName;

    /** 业务归属类型（如 {@code GENERAL}、{@code MCP_HIGH_RISK_TOOL}、{@code EXPENSE}）。 */
    private String businessType;

    /** 业务上下文载荷 JSON（高危 AI 工具场景保存工具名、风险等级与调用入参）。 */
    private String businessPayloadJson;

    /** 实例当前状态（{@code PENDING} / {@code APPROVED} / {@code REJECTED} / {@code RETURNED}）。 */
    private String status;

    /** 当前流转步骤序号（从 1 开始）。 */
    private Integer currentStep;

    /** 终态办结时间（待审时为空）。 */
    private LocalDateTime completedAt;

    public String getInstanceNo() {
        return instanceNo;
    }

    public void setInstanceNo(String instanceNo) {
        this.instanceNo = instanceNo;
    }

    public String getProcessCode() {
        return processCode;
    }

    public void setProcessCode(String processCode) {
        this.processCode = processCode;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Long getApplicantId() {
        return applicantId;
    }

    public void setApplicantId(Long applicantId) {
        this.applicantId = applicantId;
    }

    public String getApplicantName() {
        return applicantName;
    }

    public void setApplicantName(String applicantName) {
        this.applicantName = applicantName;
    }

    public String getBusinessType() {
        return businessType;
    }

    public void setBusinessType(String businessType) {
        this.businessType = businessType;
    }

    public String getBusinessPayloadJson() {
        return businessPayloadJson;
    }

    public void setBusinessPayloadJson(String businessPayloadJson) {
        this.businessPayloadJson = businessPayloadJson;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getCurrentStep() {
        return currentStep;
    }

    public void setCurrentStep(Integer currentStep) {
        this.currentStep = currentStep;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }
}
