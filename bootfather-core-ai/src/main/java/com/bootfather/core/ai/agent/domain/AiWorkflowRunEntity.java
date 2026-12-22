package com.bootfather.core.ai.agent.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
import java.time.LocalDateTime;

/**
 * Agent 工作流运行实例实体（对应表 {@code bf_ai_workflow_run}，记录状态图引擎、运行态与最终快照）。
 */
@TableName("bf_ai_workflow_run")
public class AiWorkflowRunEntity extends AuditableEntity {

    /** 业务唯一运行编号（供 {@code /runs/{runId}} 检索与 Checkpoint 恢复关联）。 */
    private String runId;

    /** 关联工作流定义主键。 */
    private Long workflowId;

    /** 冗余工作流编码。 */
    private String workflowCode;

    /** 冗余工作流名称。 */
    private String workflowName;

    /** 实际履约的状态图引擎标识（如 {@code SPRING_AI_ALIBABA_GRAPH}）。 */
    private String engineName;

    /** 运行状态（RUNNING / PAUSED_CHECKPOINT / COMPLETED / FAILED）。 */
    private String status;

    /** 当前暂停节点或最后执行完成的节点标识。 */
    private String currentNodeId;

    /** 已累计成功执行的节点总步数。 */
    private Integer stepsExecuted;

    /** 初始任务输入文本（经脱敏安全保存）。 */
    private String inputPrompt;

    /** 最终输出摘要或暂停原因说明。 */
    private String outputSummary;

    /** 最新完整工作流状态快照 JSON。 */
    private String finalStateJson;

    /** 本次运行使用的模型提供方编码。 */
    private String providerCode;

    /** 本次运行使用的模型名称。 */
    private String modelName;

    /** 发起人用户主键。 */
    private Long triggeredByUserId;

    /** 发起人账号。 */
    private String triggeredByUsername;

    /** 发起人所属部门主键。 */
    private Long departmentId;

    /** 运行启动时间。 */
    private LocalDateTime startedAt;

    /** 运行完成时间（暂停或执行中时为空）。 */
    private LocalDateTime completedAt;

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

    public String getWorkflowCode() {
        return workflowCode;
    }

    public void setWorkflowCode(String workflowCode) {
        this.workflowCode = workflowCode;
    }

    public String getWorkflowName() {
        return workflowName;
    }

    public void setWorkflowName(String workflowName) {
        this.workflowName = workflowName;
    }

    public String getEngineName() {
        return engineName;
    }

    public void setEngineName(String engineName) {
        this.engineName = engineName;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getCurrentNodeId() {
        return currentNodeId;
    }

    public void setCurrentNodeId(String currentNodeId) {
        this.currentNodeId = currentNodeId;
    }

    public Integer getStepsExecuted() {
        return stepsExecuted;
    }

    public void setStepsExecuted(Integer stepsExecuted) {
        this.stepsExecuted = stepsExecuted;
    }

    public String getInputPrompt() {
        return inputPrompt;
    }

    public void setInputPrompt(String inputPrompt) {
        this.inputPrompt = inputPrompt;
    }

    public String getOutputSummary() {
        return outputSummary;
    }

    public void setOutputSummary(String outputSummary) {
        this.outputSummary = outputSummary;
    }

    public String getFinalStateJson() {
        return finalStateJson;
    }

    public void setFinalStateJson(String finalStateJson) {
        this.finalStateJson = finalStateJson;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public Long getTriggeredByUserId() {
        return triggeredByUserId;
    }

    public void setTriggeredByUserId(Long triggeredByUserId) {
        this.triggeredByUserId = triggeredByUserId;
    }

    public String getTriggeredByUsername() {
        return triggeredByUsername;
    }

    public void setTriggeredByUsername(String triggeredByUsername) {
        this.triggeredByUsername = triggeredByUsername;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }
}
