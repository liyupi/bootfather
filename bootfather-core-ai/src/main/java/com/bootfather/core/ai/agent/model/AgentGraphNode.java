package com.bootfather.core.ai.agent.model;

import java.util.Map;

/**
 * Agent 状态图工作流节点定义（纯领域值对象，零上游框架依赖）。
 *
 * @param nodeId          节点唯一标识（如 {@code guard_check} / {@code human_review_gate}）
 * @param nodeName        节点中文展示名称
 * @param nodeType        节点类型（{@code GUARD_CHECK} / {@code RAG_ENRICH} / {@code MCP_TOOL} /
 *                        {@code HUMAN_APPROVAL} / {@code LLM_SYNTHESIZE}）
 * @param config          节点专属配置字典（如 {@code toolName} / {@code topK} / {@code systemPrompt}）
 * @param interruptBefore 进入该节点执行前是否默认触发人工 Checkpoint 暂停
 */
public record AgentGraphNode(
        String nodeId,
        String nodeName,
        String nodeType,
        Map<String, Object> config,
        boolean interruptBefore
) {
}
