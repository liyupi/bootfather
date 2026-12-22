package com.bootfather.core.ai.agent.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * Agent 状态图工作流定义实体（对应表 {@code bf_ai_workflow_def}）。
 */
@TableName("bf_ai_workflow_def")
public class AiWorkflowDefEntity extends AuditableEntity {

    /** 工作流唯一编码（同租户唯一，如 {@code enterprise-incident-triage}）。 */
    private String workflowCode;

    /** 工作流中文展示名称。 */
    private String workflowName;

    /** 工作流业务场景说明。 */
    private String description;

    /** 拓扑节点定义 JSON 数组（反序列化为 {@code List<AgentGraphNode>}）。 */
    private String nodesJson;

    /** 单次运行允许执行的最大步数上限。 */
    private Integer maxSteps;

    /** 默认使用的模型提供方编码（为空时跟随网关路由优先级）。 */
    private String defaultProviderCode;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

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

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getNodesJson() {
        return nodesJson;
    }

    public void setNodesJson(String nodesJson) {
        this.nodesJson = nodesJson;
    }

    public Integer getMaxSteps() {
        return maxSteps;
    }

    public void setMaxSteps(Integer maxSteps) {
        this.maxSteps = maxSteps;
    }

    public String getDefaultProviderCode() {
        return defaultProviderCode;
    }

    public void setDefaultProviderCode(String defaultProviderCode) {
        this.defaultProviderCode = defaultProviderCode;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
