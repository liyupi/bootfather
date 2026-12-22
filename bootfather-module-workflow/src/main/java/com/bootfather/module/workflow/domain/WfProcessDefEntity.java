package com.bootfather.module.workflow.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 审批流程模板定义实体（对应表 {@code bf_wf_process_def}）。
 *
 * <p>定义审批模式（{@code OR_SIGN} 或签 / {@code AND_SIGN} 会签）及预设审批人用户 ID 集合。</p>
 */
@TableName("bf_wf_process_def")
public class WfProcessDefEntity extends AuditableEntity {

    /** 流程唯一编码（例如 {@code mcp-high-risk-approval}、{@code expense-approval}）。 */
    private String processCode;

    /** 流程展示名称。 */
    private String processName;

    /** 审批会签模式（{@code OR_SIGN}=任一人通过即结束，{@code AND_SIGN}=所有非转办任务均通过才结束）。 */
    private String approvalMode;

    /** 审批人用户 ID 列表 JSON（例如 {@code [400, 401]}，与首步骤节点同步以保持向后兼容）。 */
    private String approverUserIdsJson;

    /** 多步骤审批节点编排 JSON（顺序数组，每项包含 {@code stepOrder / nodeName / approvalMode / approverUserIds}）。 */
    private String nodesJson;

    /** 流程业务说明。 */
    private String description;

    /** 启用状态（{@code ACTIVE} / {@code DISABLED}）。 */
    private String status;

    public String getProcessCode() {
        return processCode;
    }

    public void setProcessCode(String processCode) {
        this.processCode = processCode;
    }

    public String getProcessName() {
        return processName;
    }

    public void setProcessName(String processName) {
        this.processName = processName;
    }

    public String getApprovalMode() {
        return approvalMode;
    }

    public void setApprovalMode(String approvalMode) {
        this.approvalMode = approvalMode;
    }

    public String getApproverUserIdsJson() {
        return approverUserIdsJson;
    }

    public void setApproverUserIdsJson(String approverUserIdsJson) {
        this.approverUserIdsJson = approverUserIdsJson;
    }

    public String getNodesJson() {
        return nodesJson;
    }

    public void setNodesJson(String nodesJson) {
        this.nodesJson = nodesJson;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
