package com.bootfather.core.ai.agent.seam;

import com.bootfather.core.ai.agent.model.AgentGraphExecutionOutcome;
import com.bootfather.core.ai.agent.model.AgentGraphNode;
import com.bootfather.core.ai.agent.model.AgentGraphPlan;
import com.bootfather.core.ai.agent.model.AgentGraphStepResult;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Agent 状态图执行引擎防腐能力缝隙（Capability Seam）。
 *
 * <p>严格遵守 BootFather AI 防腐层红线：{@code bootfather-core-ai} 仅面向本纯 Java 领域接口编程，
 * 真正的 Spring AI Alibaba 2.1 {@code StateGraph} 装配与调度全部收敛在
 * {@code bootfather-ai-adapter-springai} 模块内实现。</p>
 */
public interface AgentGraphEngineSeam {

    /**
     * 断点恢复时的起始暂停节点 ID（用于在条件分支图中精确从暂停节点继续，防止误执行已跳过分支）。
     */
    String STATE_KEY_RESUME_FROM_NODE = "__bf_resume_from_node";

    /**
     * 断点恢复前已累计执行的节点步数（用于跨暂停/恢复持续执行 {@code maxSteps} 预算限制）。
     */
    String STATE_KEY_PRIOR_STEPS = "__bf_prior_steps";

    /**
     * 返回底层状态图引擎标识（例如 {@code SPRING_AI_ALIBABA_GRAPH}）。
     *
     * @return 引擎名称
     */
    String engineName();

    /**
     * 编译并执行（或从 Checkpoint 断点恢复执行）指定的 Agent 工作流计划。
     *
     * @param plan               工作流节点拓扑计划
     * @param initialState       初始状态或从最新 Checkpoint 恢复的状态快照
     * @param completedNodeIds   已持久化完成的节点集合（恢复执行时必须严格跳过，不得重复执行）
     * @param nodeExecutor       单个节点的业务执行回调
     * @param checkpointRecorder 每当一个节点成功完成后的 Checkpoint 落库回调
     * @return 本轮状态图执行终态与最新状态快照
     */
    AgentGraphExecutionOutcome execute(
            AgentGraphPlan plan,
            Map<String, Object> initialState,
            Set<String> completedNodeIds,
            BiFunction<AgentGraphNode, Map<String, Object>, AgentGraphStepResult> nodeExecutor,
            BiConsumer<String, Map<String, Object>> checkpointRecorder
    );
}
