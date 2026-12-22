package com.bootfather.core.ai.agent.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * Agent 工作流持久化 Checkpoint 快照实体（对应表 {@code bf_ai_workflow_checkpoint}，仅追加写入）。
 *
 * <p>用于在节点完成后持久化完整状态快照、支持人工审批节点中断以及进程重启后的精准断点续跑。</p>
 */
@TableName("bf_ai_workflow_checkpoint")
public class AiWorkflowCheckpointEntity {

    /** 雪花主键。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 所属租户 ID。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 所属运行实例编号。 */
    private String runId;

    /** 所属工作流定义主键。 */
    private Long workflowId;

    /** 顺序步号（同一 runId 下单调递增）。 */
    private Integer stepIndex;

    /** 对应的节点标识。 */
    private String nodeId;

    /** 对应的节点名称。 */
    private String nodeName;

    /** 对应的节点类型。 */
    private String nodeType;

    /** Checkpoint 状态（COMPLETED / PAUSED_CHECKPOINT / FAILED）。 */
    private String checkpointStatus;

    /** 完整状态字典序列化 JSON。 */
    private String stateJson;

    /** 本步检查点摘要说明。 */
    private String note;

    /** 持久化时间。 */
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public Long getWorkflowId() {
        return workflowId;
    }

    public void setWorkflowId(Long workflowId) {
        this.workflowId = workflowId;
    }

    public Integer getStepIndex() {
        return stepIndex;
    }

    public void setStepIndex(Integer stepIndex) {
        this.stepIndex = stepIndex;
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getNodeName() {
        return nodeName;
    }

    public void setNodeName(String nodeName) {
        this.nodeName = nodeName;
    }

    public String getNodeType() {
        return nodeType;
    }

    public void setNodeType(String nodeType) {
        this.nodeType = nodeType;
    }

    public String getCheckpointStatus() {
        return checkpointStatus;
    }

    public void setCheckpointStatus(String checkpointStatus) {
        this.checkpointStatus = checkpointStatus;
    }

    public String getStateJson() {
        return stateJson;
    }

    public void setStateJson(String stateJson) {
        this.stateJson = stateJson;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
