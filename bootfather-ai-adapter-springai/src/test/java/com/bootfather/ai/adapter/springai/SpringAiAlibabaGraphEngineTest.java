package com.bootfather.ai.adapter.springai;

import com.bootfather.core.ai.agent.model.AgentGraphExecutionOutcome;
import com.bootfather.core.ai.agent.model.AgentGraphNode;
import com.bootfather.core.ai.agent.model.AgentGraphPlan;
import com.bootfather.core.ai.agent.model.AgentGraphStepResult;
import com.bootfather.core.ai.agent.seam.AgentGraphEngineSeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 真实 Spring AI Alibaba 2.1 {@code StateGraph} 执行引擎单元测试（验证顺序执行、Checkpoint 暂停短路与零重复断点恢复）。
 */
class SpringAiAlibabaGraphEngineTest {

    private final SpringAiAlibabaGraphEngine engine = new SpringAiAlibabaGraphEngine();

    @Test
    @DisplayName("StateGraph executes sequentially, persists checkpoints, and produces COMPLETED outcome")
    void fullSequentialExecutionThroughStateGraph() {
        List<AgentGraphNode> nodes = List.of(
                new AgentGraphNode("step_a", "节点A", "GUARD_CHECK", Map.of(), false),
                new AgentGraphNode("step_b", "节点B", "RAG_ENRICH", Map.of(), false),
                new AgentGraphNode("step_c", "节点C", "LLM_SYNTHESIZE", Map.of(), false)
        );
        AgentGraphPlan plan = new AgentGraphPlan(1L, "unit-seq", "run-seq-1", nodes, 10);

        List<String> executed = new ArrayList<>();
        List<String> checkpoints = new ArrayList<>();

        AgentGraphExecutionOutcome outcome = engine.execute(
                plan,
                Map.of("seed", "hello"),
                Set.of(),
                (node, state) -> {
                    executed.add(node.nodeId());
                    return new AgentGraphStepResult(
                            node.nodeId(),
                            "COMPLETED",
                            Map.of("visited_" + node.nodeId(), true),
                            "done:" + node.nodeId()
                    );
                },
                (nodeId, state) -> checkpoints.add(nodeId)
        );

        assertThat(engine.engineName()).isEqualTo("SPRING_AI_ALIBABA_GRAPH");
        assertThat(outcome.finalStatus()).isEqualTo("COMPLETED");
        assertThat(outcome.currentNodeId()).isEqualTo("step_c");
        assertThat(outcome.stepsExecuted()).isEqualTo(3);
        assertThat(executed).containsExactly("step_a", "step_b", "step_c");
        assertThat(checkpoints).containsExactly("step_a", "step_b", "step_c");
        assertThat(outcome.finalState())
                .containsEntry("seed", "hello")
                .containsEntry("visited_step_a", true)
                .containsEntry("visited_step_b", true)
                .containsEntry("visited_step_c", true);
    }

    @Test
    @DisplayName("StateGraph short-circuits on PAUSED_CHECKPOINT and resumes without re-executing completed nodes")
    void pauseAtCheckpointAndResumeSkipsCompletedNodes() {
        List<AgentGraphNode> nodes = List.of(
                new AgentGraphNode("guard_check", "护栏检查", "GUARD_CHECK", Map.of(), false),
                new AgentGraphNode("rag_enrich", "知识检索", "RAG_ENRICH", Map.of(), false),
                new AgentGraphNode("human_review_gate", "人工审批", "HUMAN_APPROVAL", Map.of(), true),
                new AgentGraphNode("final_report", "综合报告", "LLM_SYNTHESIZE", Map.of(), false)
        );
        AgentGraphPlan plan = new AgentGraphPlan(8001L, "enterprise-incident-triage", "run-pause-1", nodes, 10);

        List<String> totalExecutions = new ArrayList<>();
        List<String> phase1Checkpoints = new ArrayList<>();
        AtomicBoolean approved = new AtomicBoolean(false);

        AgentGraphExecutionOutcome phase1 = engine.execute(
                plan,
                Map.of("prompt", "排查生产告警"),
                Set.of(),
                (node, state) -> {
                    if ("human_review_gate".equals(node.nodeId()) && !approved.get()) {
                        return new AgentGraphStepResult(
                                node.nodeId(),
                                "PAUSED_CHECKPOINT",
                                Map.of("pausedAt", node.nodeId()),
                                "等待人工审批"
                        );
                    }
                    totalExecutions.add(node.nodeId());
                    return new AgentGraphStepResult(
                            node.nodeId(),
                            "COMPLETED",
                            Map.of("done_" + node.nodeId(), "ok"),
                            "completed:" + node.nodeId()
                    );
                },
                (nodeId, state) -> phase1Checkpoints.add(nodeId)
        );

        assertThat(phase1.finalStatus()).isEqualTo("PAUSED_CHECKPOINT");
        assertThat(phase1.currentNodeId()).isEqualTo("human_review_gate");
        assertThat(phase1.stepsExecuted()).isEqualTo(2);
        assertThat(totalExecutions).containsExactly("guard_check", "rag_enrich");
        assertThat(phase1Checkpoints).containsExactly("guard_check", "rag_enrich");

        // Resume phase: approve and pass previously completed nodes so StateGraph skips them cleanly
        approved.set(true);
        List<String> phase2Checkpoints = new ArrayList<>();
        Map<String, Object> resumedInput = new LinkedHashMap<>(phase1.finalState());
        resumedInput.put("approvalComment", "审批通过");

        AgentGraphExecutionOutcome phase2 = engine.execute(
                plan,
                resumedInput,
                Set.copyOf(phase1Checkpoints),
                (node, state) -> {
                    totalExecutions.add(node.nodeId());
                    return new AgentGraphStepResult(
                            node.nodeId(),
                            "COMPLETED",
                            Map.of("done_" + node.nodeId(), "ok"),
                            "resumed:" + node.nodeId()
                    );
                },
                (nodeId, state) -> phase2Checkpoints.add(nodeId)
        );

        assertThat(phase2.finalStatus()).isEqualTo("COMPLETED");
        assertThat(phase2.currentNodeId()).isEqualTo("final_report");
        assertThat(phase2.stepsExecuted()).isEqualTo(2);
        assertThat(phase2Checkpoints).containsExactly("human_review_gate", "final_report");
        // Verify guard_check and rag_enrich were executed EXACTLY ONCE across start + resume!
        assertThat(totalExecutions).containsExactly(
                "guard_check", "rag_enrich", "human_review_gate", "final_report");
        assertThat(phase2.finalState())
                .containsEntry("done_guard_check", "ok")
                .containsEntry("done_rag_enrich", "ok")
                .containsEntry("done_human_review_gate", "ok")
                .containsEntry("done_final_report", "ok")
                .containsEntry("approvalComment", "审批通过");
    }

    @Test
    @DisplayName("StateGraph supports conditional routing edges (conditionField / whenEquals / nextNodeId)")
    void conditionalRoutingEdgesJumpToMatchedBranchAndSkipUnmatchedNodes() {
        List<AgentGraphNode> nodes = List.of(
                new AgentGraphNode(
                        "triage_node",
                        "风险分诊",
                        "GUARD_CHECK",
                        Map.of("conditionField", "severity", "whenEquals", "CRITICAL", "nextNodeId", "escalate_node"),
                        false
                ),
                new AgentGraphNode(
                        "normal_node",
                        "常规处理",
                        "LLM_SYNTHESIZE",
                        Map.of("defaultNextNodeId", "END"),
                        false
                ),
                new AgentGraphNode("escalate_node", "紧急升级", "HUMAN_APPROVAL", Map.of(), false)
        );
        AgentGraphPlan plan = new AgentGraphPlan(8002L, "cond-route-flow", "run-cond-1", nodes, 10);

        List<String> highExecuted = new ArrayList<>();
        AgentGraphExecutionOutcome criticalOutcome = engine.execute(
                plan,
                Map.of("severity", "CRITICAL"),
                Set.of(),
                (node, state) -> {
                    highExecuted.add(node.nodeId());
                    return new AgentGraphStepResult(node.nodeId(), "COMPLETED", Map.of("ran_" + node.nodeId(), true), "ok");
                },
                null
        );
        assertThat(criticalOutcome.finalStatus()).isEqualTo("COMPLETED");
        assertThat(highExecuted).containsExactly("triage_node", "escalate_node");

        List<String> normalExecuted = new ArrayList<>();
        AgentGraphExecutionOutcome normalOutcome = engine.execute(
                plan,
                Map.of("severity", "LOW"),
                Set.of(),
                (node, state) -> {
                    normalExecuted.add(node.nodeId());
                    return new AgentGraphStepResult(node.nodeId(), "COMPLETED", Map.of("ran_" + node.nodeId(), true), "ok");
                },
                null
        );
        assertThat(normalOutcome.finalStatus()).isEqualTo("COMPLETED");
        assertThat(normalExecuted).containsExactly("triage_node", "normal_node");
    }

    @Test
    @DisplayName("Resuming a paused conditional branch starts at paused node and NEVER runs skipped sibling branch")
    void resumingPausedConditionalBranchNeverExecutesSkippedBranch() {
        List<AgentGraphNode> nodes = List.of(
                new AgentGraphNode(
                        "triage_node",
                        "风险分诊",
                        "GUARD_CHECK",
                        Map.of("conditionField", "severity", "whenEquals", "CRITICAL", "nextNodeId", "escalate_gate"),
                        false
                ),
                new AgentGraphNode(
                        "normal_branch",
                        "常规分支",
                        "LLM_SYNTHESIZE",
                        Map.of("defaultNextNodeId", "END"),
                        false
                ),
                new AgentGraphNode("escalate_gate", "紧急升级审批", "HUMAN_APPROVAL", Map.of(), true),
                new AgentGraphNode("escalate_action", "紧急隔离执行", "LLM_SYNTHESIZE", Map.of(), false)
        );
        AgentGraphPlan plan = new AgentGraphPlan(8003L, "cond-pause-resume", "run-cond-pause-1", nodes, 10);

        List<String> executed = new ArrayList<>();
        List<String> phase1Checkpoints = new ArrayList<>();
        AtomicBoolean approved = new AtomicBoolean(false);

        AgentGraphExecutionOutcome phase1 = engine.execute(
                plan,
                Map.of("severity", "CRITICAL"),
                Set.of(),
                (node, state) -> {
                    if ("escalate_gate".equals(node.nodeId()) && !approved.get()) {
                        return new AgentGraphStepResult(
                                node.nodeId(), "PAUSED_CHECKPOINT", Map.of("pausedAtNode", node.nodeId()), "等待审批");
                    }
                    executed.add(node.nodeId());
                    return new AgentGraphStepResult(node.nodeId(), "COMPLETED", Map.of("ran_" + node.nodeId(), true), "ok");
                },
                (nodeId, state) -> phase1Checkpoints.add(nodeId)
        );

        assertThat(phase1.finalStatus()).isEqualTo("PAUSED_CHECKPOINT");
        assertThat(phase1.currentNodeId()).isEqualTo("escalate_gate");
        assertThat(executed).containsExactly("triage_node");

        // Resume directly from escalate_gate -> normal_branch MUST NEVER execute!
        approved.set(true);
        Map<String, Object> resumedInput = new LinkedHashMap<>(phase1.finalState());
        resumedInput.put(AgentGraphEngineSeam.STATE_KEY_RESUME_FROM_NODE, "escalate_gate");
        resumedInput.put(AgentGraphEngineSeam.STATE_KEY_PRIOR_STEPS, phase1.stepsExecuted());

        AgentGraphExecutionOutcome phase2 = engine.execute(
                plan,
                resumedInput,
                Set.copyOf(phase1Checkpoints),
                (node, state) -> {
                    executed.add(node.nodeId());
                    return new AgentGraphStepResult(node.nodeId(), "COMPLETED", Map.of("ran_" + node.nodeId(), true), "ok");
                },
                null
        );

        assertThat(phase2.finalStatus()).isEqualTo("COMPLETED");
        assertThat(phase2.currentNodeId()).isEqualTo("escalate_action");
        assertThat(executed).containsExactly("triage_node", "escalate_gate", "escalate_action");
        assertThat(executed).doesNotContain("normal_branch");
    }

    @Test
    @DisplayName("Cumulative maxSteps budget is enforced across pause and resume without resetting")
    void cumulativeMaxStepsEnforcedAcrossPauseAndResume() {
        List<AgentGraphNode> nodes = List.of(
                new AgentGraphNode("step_1", "步骤1", "GUARD_CHECK", Map.of(), false),
                new AgentGraphNode("step_2", "步骤2", "RAG_ENRICH", Map.of(), false),
                new AgentGraphNode("step_3", "审批", "HUMAN_APPROVAL", Map.of(), true),
                new AgentGraphNode("step_4", "步骤4", "LLM_SYNTHESIZE", Map.of(), false)
        );
        // maxSteps = 3: phase1 executes 2 steps (step_1, step_2), phase2 executes step_3 (total 3) then blocks step_4!
        AgentGraphPlan plan = new AgentGraphPlan(8004L, "budget-flow", "run-budget-1", nodes, 3);

        List<String> phase1Checkpoints = new ArrayList<>();
        AgentGraphExecutionOutcome phase1 = engine.execute(
                plan,
                Map.of(),
                Set.of(),
                (node, state) -> {
                    if ("step_3".equals(node.nodeId())) {
                        return new AgentGraphStepResult(
                                node.nodeId(), "PAUSED_CHECKPOINT", Map.of("pausedAtNode", "step_3"), "pause");
                    }
                    return new AgentGraphStepResult(node.nodeId(), "COMPLETED", Map.of(), "ok");
                },
                (nodeId, state) -> phase1Checkpoints.add(nodeId)
        );
        assertThat(phase1.finalStatus()).isEqualTo("PAUSED_CHECKPOINT");
        assertThat(phase1.stepsExecuted()).isEqualTo(2);

        Map<String, Object> resumedInput = new LinkedHashMap<>(phase1.finalState());
        resumedInput.put(AgentGraphEngineSeam.STATE_KEY_RESUME_FROM_NODE, "step_3");
        resumedInput.put(AgentGraphEngineSeam.STATE_KEY_PRIOR_STEPS, phase1.stepsExecuted());

        AgentGraphExecutionOutcome phase2 = engine.execute(
                plan,
                resumedInput,
                Set.copyOf(phase1Checkpoints),
                (node, state) -> new AgentGraphStepResult(node.nodeId(), "COMPLETED", Map.of(), "ok"),
                null
        );
        assertThat(phase2.finalStatus()).isEqualTo("FAILED");
        assertThat(phase2.currentNodeId()).isEqualTo("step_4");
        assertThat(phase2.stepsExecuted()).isEqualTo(1);
        assertThat(phase2.outputSummary()).contains("最大步数限制: 3");
    }

    @Test
    @DisplayName("Unwraps BootFatherException thrown inside async graph node instead of leaking CompletionException")
    void unwrapsBootFatherExceptionFromAsyncNode() {
        List<AgentGraphNode> nodes = List.of(
                new AgentGraphNode("quota_node", "配额检查", "LLM_SYNTHESIZE", Map.of(), false)
        );
        AgentGraphPlan plan = new AgentGraphPlan(8005L, "unwrap-err", "run-unwrap-1", nodes, 5);

        assertThatThrownBy(() -> engine.execute(
                plan,
                Map.of(),
                Set.of(),
                (node, state) -> {
                    throw new BootFatherException(StandardErrorCode.AI_QUOTA_EXCEEDED, "配额已耗尽");
                },
                null
        ))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AI_QUOTA_EXCEEDED));
    }
}
