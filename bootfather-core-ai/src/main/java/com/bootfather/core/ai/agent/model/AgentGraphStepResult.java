package com.bootfather.core.ai.agent.model;

import java.util.Map;

/**
 * Agent 状态图单个节点的执行产出。
 *
 * @param nodeId     节点标识
 * @param status     节点产出状态（{@code COMPLETED} / {@code PAUSED_CHECKPOINT} / {@code FAILED}）
 * @param statePatch 需要合并写回工作流状态的增量键值补丁
 * @param note       节点执行摘要说明（用于 Checkpoint 展示与最终总结）
 */
public record AgentGraphStepResult(
        String nodeId,
        String status,
        Map<String, Object> statePatch,
        String note
) {
}
