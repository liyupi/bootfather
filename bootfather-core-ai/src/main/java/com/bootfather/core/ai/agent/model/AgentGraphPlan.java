package com.bootfather.core.ai.agent.model;

import java.util.List;

/**
 * Agent 状态图单次运行执行计划。
 *
 * @param workflowId   工作流定义主键
 * @param workflowCode 工作流唯一编码
 * @param runId        本次运行唯一标识（用于状态图 threadId 与 Checkpoint 关联）
 * @param nodes        按拓扑顺序排列的执行节点列表
 * @param maxSteps     允许执行的最大节点步数上限
 */
public record AgentGraphPlan(
        Long workflowId,
        String workflowCode,
        String runId,
        List<AgentGraphNode> nodes,
        int maxSteps
) {
}
