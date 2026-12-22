package com.bootfather.module.workflow.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
import java.time.LocalDateTime;

/**
 * 审批待办/已办任务明细实体（对应表 {@code bf_wf_task}）。
 *
 * <p>记录每位审批人的独立裁决（{@code PENDING} / {@code APPROVED} / {@code REJECTED} /
 * {@code TRANSFERRED} / {@code RETURNED} / {@code AUTO_CLOSED}）与审批意见。</p>
 */
@TableName("bf_wf_task")
public class WfTaskEntity extends AuditableEntity {

    /** 所属审批实例主键。 */
    private Long instanceId;

    /** 所属多级审批步骤序号（从 1 开始）。 */
    private Integer stepOrder;

    /** 所属审批步骤节点名称。 */
    private String stepName;

    /** 任务办理人用户主键。 */
    private Long assigneeId;

    /** 任务办理人显示名称。 */
    private String assigneeName;

    /** 任务裁决状态（{@code PENDING} / {@code APPROVED} / {@code REJECTED} / {@code TRANSFERRED} / {@code RETURNED}）。 */
    private String decision;

    /**
     * 审批批注或转办/退回原因（物理列 {@code decision_comment}）。
     *
     * <p>WHY: 达梦 DM8 与 Oracle 将 {@code COMMENT} 视为强保留关键字，MyBatis-Plus 在字段名与列名不同时
     * 会生成 {@code decision_comment AS comment} 别名仍触发 DM8 语法错误；因此实体属性与物理列统一命名为
     * {@code decisionComment}/{@code decision_comment}，对外 REST 视图 {@code WfTaskView} 仍保持 {@code comment}。</p>
     */
    private String decisionComment;

    /** 实际办理时间戳（待办时为空）。 */
    private LocalDateTime actedAt;

    public Long getInstanceId() {
        return instanceId;
    }

    public void setInstanceId(Long instanceId) {
        this.instanceId = instanceId;
    }

    public Integer getStepOrder() {
        return stepOrder;
    }

    public void setStepOrder(Integer stepOrder) {
        this.stepOrder = stepOrder;
    }

    public String getStepName() {
        return stepName;
    }

    public void setStepName(String stepName) {
        this.stepName = stepName;
    }

    public Long getAssigneeId() {
        return assigneeId;
    }

    public void setAssigneeId(Long assigneeId) {
        this.assigneeId = assigneeId;
    }

    public String getAssigneeName() {
        return assigneeName;
    }

    public void setAssigneeName(String assigneeName) {
        this.assigneeName = assigneeName;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }

    public String getDecisionComment() {
        return decisionComment;
    }

    public void setDecisionComment(String decisionComment) {
        this.decisionComment = decisionComment;
    }

    public LocalDateTime getActedAt() {
        return actedAt;
    }

    public void setActedAt(LocalDateTime actedAt) {
        this.actedAt = actedAt;
    }
}
