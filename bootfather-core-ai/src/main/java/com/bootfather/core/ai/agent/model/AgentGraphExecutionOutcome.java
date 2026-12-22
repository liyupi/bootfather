package com.bootfather.core.ai.agent.model;

import java.util.Map;

/**
 * Agent 状态图一次运行或恢复执行的最终结果。
 *
 * @param finalStatus   本次调度终态（{@code COMPLETED} / {@code PAUSED_CHECKPOINT} / {@code FAILED}）
 * @param currentNodeId 最后停留或刚完成执行的节点标识
 * @param stepsExecuted 本轮实际成功执行的节点数
 * @param finalState    当前累计的完整工作流状态快照
 * @param outputSummary 人类可读的结果或暂停原因摘要
 */
public record AgentGraphExecutionOutcome(
        String finalStatus,
        String currentNodeId,
        int stepsExecuted,
        Map<String, Object> finalState,
        String outputSummary
) {
}
