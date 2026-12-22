package com.bootfather.ai.adapter.springai;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.AsyncEdgeAction;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.alibaba.cloud.ai.graph.state.strategy.ReplaceStrategy;
import com.bootfather.core.ai.agent.model.AgentGraphExecutionOutcome;
import com.bootfather.core.ai.agent.model.AgentGraphNode;
import com.bootfather.core.ai.agent.model.AgentGraphPlan;
import com.bootfather.core.ai.agent.model.AgentGraphStepResult;
import com.bootfather.core.ai.agent.seam.AgentGraphEngineSeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * 基于真实 Spring AI Alibaba 2.1 {@link StateGraph} / {@link CompiledGraph} 的 Agent 状态图执行适配器。
 *
 * <p>严格收敛在防腐层模块 {@code bootfather-ai-adapter-springai} 内，实现 {@link AgentGraphEngineSeam}：
 * <ul>
 *   <li>动态将待执行节点装配为真实 {@code StateGraph} 节点与条件短路边（命中 {@code PAUSED_CHECKPOINT}
 *       或 {@code FAILED} 时立即经条件边短路至 {@link StateGraph#END}）；</li>
 *   <li>断点恢复时自动剔除 {@code completedNodeIds} 中的已完成节点，仅从暂停节点往后构图，确保零重复执行；</li>
 *   <li>每完成一个节点即回调 {@code checkpointRecorder} 供外层持久化最新状态快照。</li>
 * </ul>
 * </p>
 */
public class SpringAiAlibabaGraphEngine implements AgentGraphEngineSeam {

    public static final String ENGINE_NAME = "SPRING_AI_ALIBABA_GRAPH";

    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_PAUSED_CHECKPOINT = "PAUSED_CHECKPOINT";
    private static final String STATUS_FAILED = "FAILED";

    private static final String KEY_STATUS = "__bf_status";
    private static final String KEY_CURRENT_NODE = "__bf_current_node";
    private static final String KEY_SUMMARY = "__bf_summary";
    private static final String KEY_STEPS_EXECUTED = "__bf_steps_executed";
    private static final String KEY_WORKFLOW_STATE = "__bf_workflow_state";

    @Override
    public String engineName() {
        return ENGINE_NAME;
    }

    @Override
    public AgentGraphExecutionOutcome execute(
            AgentGraphPlan plan,
            Map<String, Object> initialState,
            Set<String> completedNodeIds,
            BiFunction<AgentGraphNode, Map<String, Object>, AgentGraphStepResult> nodeExecutor,
            BiConsumer<String, Map<String, Object>> checkpointRecorder) {
        if (plan == null || plan.nodes() == null || plan.nodes().isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "工作流执行计划节点不能为空");
        }
        Map<String, Object> safeInitial = initialState == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(initialState);
        String explicitResumeNode = extractNonBlankString(
                safeInitial.remove(AgentGraphEngineSeam.STATE_KEY_RESUME_FROM_NODE));
        int priorSteps = Math.max(0, extractInt(safeInitial.remove(AgentGraphEngineSeam.STATE_KEY_PRIOR_STEPS)));
        Set<String> completed = completedNodeIds == null ? Collections.emptySet() : completedNodeIds;

        List<AgentGraphNode> pendingNodes = new ArrayList<>();
        Set<String> pendingNodeIds = new LinkedHashSet<>();
        for (AgentGraphNode node : plan.nodes()) {
            if (!completed.contains(node.nodeId())) {
                pendingNodes.add(node);
                pendingNodeIds.add(node.nodeId());
            }
        }
        if (pendingNodes.isEmpty()) {
            String lastNodeId = plan.nodes().get(plan.nodes().size() - 1).nodeId();
            return new AgentGraphExecutionOutcome(STATUS_COMPLETED, lastNodeId, 0, safeInitial, "所有工作流节点均已完成");
        }

        String startNodeId = resolveStartNodeId(pendingNodes, pendingNodeIds, explicitResumeNode,
                completed, safeInitial);

        try {
            StateGraph stateGraph = buildStateGraph(
                    plan, pendingNodes, pendingNodeIds, startNodeId, priorSteps, nodeExecutor, checkpointRecorder);
            CompileConfig compileConfig = CompileConfig.builder()
                    .recursionLimit(Math.max(25, pendingNodes.size() * 2 + 5))
                    .build();
            CompiledGraph compiledGraph = stateGraph.compile(compileConfig);

            Map<String, Object> graphInputs = new LinkedHashMap<>();
            graphInputs.put(KEY_STATUS, STATUS_COMPLETED);
            graphInputs.put(KEY_CURRENT_NODE, startNodeId);
            graphInputs.put(KEY_SUMMARY, "");
            graphInputs.put(KEY_STEPS_EXECUTED, 0);
            graphInputs.put(KEY_WORKFLOW_STATE, safeInitial);

            String threadId = (plan.runId() != null && !plan.runId().isBlank())
                    ? plan.runId() : "bf-graph-" + plan.workflowCode();
            RunnableConfig runnableConfig = RunnableConfig.builder()
                    .threadId(threadId)
                    .build();

            OverAllState finalOverAllState = compiledGraph.invoke(graphInputs, runnableConfig)
                    .orElseThrow(() -> new BootFatherException(
                            StandardErrorCode.INTERNAL_ERROR, "Spring AI Alibaba StateGraph 未返回有效终态"));

            String finalStatus = finalOverAllState.value(KEY_STATUS, STATUS_COMPLETED);
            String currentNodeId = finalOverAllState.value(KEY_CURRENT_NODE, startNodeId);
            int stepsExecuted = extractInt(finalOverAllState.value(KEY_STEPS_EXECUTED).orElse(0));
            String summary = finalOverAllState.value(KEY_SUMMARY, "");
            Map<String, Object> finalState = extractWorkflowState(finalOverAllState);

            return new AgentGraphExecutionOutcome(finalStatus, currentNodeId, stepsExecuted, finalState, summary);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (GraphStateException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "装配 Spring AI Alibaba StateGraph 失败: " + ex.getMessage(), ex);
        } catch (Exception ex) {
            // 节点在 AsyncNodeAction (CompletableFuture) 中抛出的业务异常会被包装为 CompletionException，
            // 必须解包后原样透传，避免 403/429/400 被吞成 HTTP 500。
            BootFatherException unwrapped = unwrapBootFatherException(ex);
            if (unwrapped != null) {
                throw unwrapped;
            }
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "执行 Spring AI Alibaba StateGraph 失败: " + ex.getMessage(), ex);
        }
    }

    private BootFatherException unwrapBootFatherException(Throwable throwable) {
        Throwable cursor = throwable;
        int depth = 0;
        while (cursor != null && depth < 10) {
            if (cursor instanceof BootFatherException bf) {
                return bf;
            }
            cursor = cursor.getCause();
            depth++;
        }
        return null;
    }

    private StateGraph buildStateGraph(
            AgentGraphPlan plan,
            List<AgentGraphNode> pendingNodes,
            Set<String> pendingNodeIds,
            String startNodeId,
            int priorSteps,
            BiFunction<AgentGraphNode, Map<String, Object>, AgentGraphStepResult> nodeExecutor,
            BiConsumer<String, Map<String, Object>> checkpointRecorder) throws GraphStateException {

        // 先计算每个待执行节点的出边，再从 startNodeId 做可达性裁剪：
        // 断点从条件分支内部恢复时，自动剔除此前被跳过的兄弟分支节点，既防误执行也避免 StateGraph 孤立节点错误。
        Map<String, NodeRoutingPlan> routingByNodeId = new LinkedHashMap<>();
        for (int i = 0; i < pendingNodes.size(); i++) {
            AgentGraphNode currentNode = pendingNodes.get(i);
            String linearNextId = (i + 1 < pendingNodes.size()) ? pendingNodes.get(i + 1).nodeId() : StateGraph.END;
            List<ConditionalRoute> conditionalRoutes = extractConditionalRoutes(currentNode, pendingNodeIds);
            String defaultNextId = resolveDefaultNextId(currentNode, pendingNodeIds, linearNextId);
            routingByNodeId.put(currentNode.nodeId(), new NodeRoutingPlan(conditionalRoutes, defaultNextId));
        }
        Set<String> reachableNodeIds = collectReachableNodeIds(startNodeId, routingByNodeId, pendingNodeIds);
        List<AgentGraphNode> activeNodes = pendingNodes.stream()
                .filter(n -> reachableNodeIds.contains(n.nodeId()))
                .toList();

        KeyStrategyFactory keyStrategyFactory = () -> {
            Map<String, KeyStrategy> strategies = new HashMap<>();
            strategies.put(KEY_STATUS, new ReplaceStrategy());
            strategies.put(KEY_CURRENT_NODE, new ReplaceStrategy());
            strategies.put(KEY_SUMMARY, new ReplaceStrategy());
            strategies.put(KEY_STEPS_EXECUTED, new ReplaceStrategy());
            strategies.put(KEY_WORKFLOW_STATE, new ReplaceStrategy());
            return strategies;
        };

        String graphName = (plan.workflowCode() == null || plan.workflowCode().isBlank())
                ? "bootfather-workflow" : plan.workflowCode();
        StateGraph stateGraph = new StateGraph(graphName, keyStrategyFactory);

        for (AgentGraphNode node : activeNodes) {
            stateGraph.addNode(node.nodeId(), AsyncNodeAction.node_async(overAllState -> {
                Map<String, Object> workingState = extractWorkflowState(overAllState);
                int executedSoFar = extractInt(overAllState.value(KEY_STEPS_EXECUTED).orElse(0));

                if (plan.maxSteps() > 0 && (priorSteps + executedSoFar) >= plan.maxSteps()) {
                    Map<String, Object> limitUpdates = new LinkedHashMap<>();
                    limitUpdates.put(KEY_STATUS, STATUS_FAILED);
                    limitUpdates.put(KEY_CURRENT_NODE, node.nodeId());
                    limitUpdates.put(KEY_SUMMARY, "工作流累计执行步数超过最大步数限制: " + plan.maxSteps());
                    limitUpdates.put(KEY_STEPS_EXECUTED, executedSoFar);
                    limitUpdates.put(KEY_WORKFLOW_STATE, workingState);
                    return limitUpdates;
                }

                AgentGraphStepResult result = nodeExecutor.apply(node, new LinkedHashMap<>(workingState));
                if (result != null && result.statePatch() != null && !result.statePatch().isEmpty()) {
                    workingState.putAll(result.statePatch());
                }

                String stepStatus = (result == null || result.status() == null || result.status().isBlank())
                        ? STATUS_COMPLETED : result.status().trim();
                String note = (result == null || result.note() == null) ? "" : result.note();

                Map<String, Object> updates = new LinkedHashMap<>();
                updates.put(KEY_CURRENT_NODE, node.nodeId());
                updates.put(KEY_SUMMARY, note);
                updates.put(KEY_WORKFLOW_STATE, workingState);

                if (STATUS_PAUSED_CHECKPOINT.equalsIgnoreCase(stepStatus)) {
                    updates.put(KEY_STATUS, STATUS_PAUSED_CHECKPOINT);
                    updates.put(KEY_STEPS_EXECUTED, executedSoFar);
                } else if (STATUS_FAILED.equalsIgnoreCase(stepStatus)) {
                    updates.put(KEY_STATUS, STATUS_FAILED);
                    updates.put(KEY_STEPS_EXECUTED, executedSoFar);
                } else {
                    updates.put(KEY_STATUS, STATUS_COMPLETED);
                    updates.put(KEY_STEPS_EXECUTED, executedSoFar + 1);
                    if (checkpointRecorder != null) {
                        checkpointRecorder.accept(node.nodeId(), new LinkedHashMap<>(workingState));
                    }
                }
                return updates;
            }));
        }

        stateGraph.addEdge(StateGraph.START, startNodeId);

        for (AgentGraphNode currentNode : activeNodes) {
            String currentId = currentNode.nodeId();
            NodeRoutingPlan routing = routingByNodeId.get(currentId);
            List<ConditionalRoute> conditionalRoutes = routing == null ? List.of() : routing.conditionalRoutes();
            String defaultNextId = routing == null ? StateGraph.END : routing.defaultNextId();

            if (!conditionalRoutes.isEmpty() || !StateGraph.END.equals(defaultNextId)) {
                Map<String, String> edgeTargets = new LinkedHashMap<>();
                edgeTargets.put("stop", StateGraph.END);
                edgeTargets.put("continue", defaultNextId);
                for (int r = 0; r < conditionalRoutes.size(); r++) {
                    edgeTargets.put("route_" + r, conditionalRoutes.get(r).targetNodeId());
                }

                List<ConditionalRoute> activeRoutes = List.copyOf(conditionalRoutes);
                stateGraph.addConditionalEdges(
                        currentId,
                        AsyncEdgeAction.edge_async(overAllState -> {
                            String st = overAllState.value(KEY_STATUS, STATUS_COMPLETED);
                            if (STATUS_PAUSED_CHECKPOINT.equalsIgnoreCase(st)
                                    || STATUS_FAILED.equalsIgnoreCase(st)) {
                                return "stop";
                            }
                            if (!activeRoutes.isEmpty()) {
                                Map<String, Object> wfState = extractWorkflowState(overAllState);
                                for (int r = 0; r < activeRoutes.size(); r++) {
                                    ConditionalRoute route = activeRoutes.get(r);
                                    Object actual = wfState.get(route.conditionField());
                                    if (actual != null && String.valueOf(actual).equals(route.whenEquals())) {
                                        return "route_" + r;
                                    }
                                }
                            }
                            return "continue";
                        }),
                        edgeTargets
                );
            } else {
                stateGraph.addEdge(currentId, StateGraph.END);
            }
        }
        return stateGraph;
    }

    private String resolveStartNodeId(List<AgentGraphNode> pendingNodes,
                                      Set<String> pendingNodeIds,
                                      String explicitResumeNode,
                                      Set<String> completedNodeIds,
                                      Map<String, Object> initialState) {
        if (!explicitResumeNode.isBlank() && pendingNodeIds.contains(explicitResumeNode)) {
            return explicitResumeNode;
        }
        if (!completedNodeIds.isEmpty() && initialState != null) {
            String pausedAtNode = extractNonBlankString(initialState.get("pausedAtNode"));
            if (!pausedAtNode.isBlank() && pendingNodeIds.contains(pausedAtNode)) {
                return pausedAtNode;
            }
            String pausedAt = extractNonBlankString(initialState.get("pausedAt"));
            if (!pausedAt.isBlank() && pendingNodeIds.contains(pausedAt)) {
                return pausedAt;
            }
        }
        return pendingNodes.get(0).nodeId();
    }

    private Set<String> collectReachableNodeIds(String startNodeId,
                                                Map<String, NodeRoutingPlan> routingByNodeId,
                                                Set<String> pendingNodeIds) {
        Set<String> reachable = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        reachable.add(startNodeId);
        queue.add(startNodeId);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            NodeRoutingPlan routing = routingByNodeId.get(current);
            if (routing == null) {
                continue;
            }
            if (!StateGraph.END.equals(routing.defaultNextId())
                    && pendingNodeIds.contains(routing.defaultNextId())
                    && reachable.add(routing.defaultNextId())) {
                queue.add(routing.defaultNextId());
            }
            for (ConditionalRoute route : routing.conditionalRoutes()) {
                if (!StateGraph.END.equals(route.targetNodeId())
                        && pendingNodeIds.contains(route.targetNodeId())
                        && reachable.add(route.targetNodeId())) {
                    queue.add(route.targetNodeId());
                }
            }
        }
        return reachable;
    }

    private String extractNonBlankString(Object raw) {
        if (raw == null) {
            return "";
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? "" : text;
    }

    private List<ConditionalRoute> extractConditionalRoutes(AgentGraphNode node, Set<String> pendingNodeIds) {
        Map<String, Object> config = node.config();
        if (config == null || config.isEmpty()) {
            return List.of();
        }
        List<ConditionalRoute> routes = new ArrayList<>();
        // 支持节点 config 直接声明单条条件边（conditionField / whenEquals / nextNodeId）
        addRouteIfValid(routes, config.get("conditionField"), config.get("whenEquals"),
                config.get("nextNodeId"), pendingNodeIds);

        // 同时支持节点 config 中声明多条条件路由列表（routes / conditionalEdges）
        Object multiRoutes = config.containsKey("routes") ? config.get("routes") : config.get("conditionalEdges");
        if (multiRoutes instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    addRouteIfValid(routes, map.get("conditionField"), map.get("whenEquals"),
                            map.get("nextNodeId"), pendingNodeIds);
                }
            }
        }
        return routes;
    }

    private void addRouteIfValid(List<ConditionalRoute> targetList,
                                 Object rawField,
                                 Object rawWhenEquals,
                                 Object rawNextNodeId,
                                 Set<String> pendingNodeIds) {
        if (rawField == null || rawWhenEquals == null || rawNextNodeId == null) {
            return;
        }
        String field = String.valueOf(rawField).trim();
        String expected = String.valueOf(rawWhenEquals);
        String next = String.valueOf(rawNextNodeId).trim();
        if (field.isEmpty() || next.isEmpty()) {
            return;
        }
        String resolvedTarget = ("END".equalsIgnoreCase(next) || StateGraph.END.equals(next))
                ? StateGraph.END : next;
        if (StateGraph.END.equals(resolvedTarget) || pendingNodeIds.contains(resolvedTarget)) {
            targetList.add(new ConditionalRoute(field, expected, resolvedTarget));
        }
    }

    private String resolveDefaultNextId(AgentGraphNode node, Set<String> pendingNodeIds, String linearNextId) {
        Map<String, Object> config = node.config();
        if (config != null && config.get("defaultNextNodeId") != null) {
            String candidate = String.valueOf(config.get("defaultNextNodeId")).trim();
            if ("END".equalsIgnoreCase(candidate) || StateGraph.END.equals(candidate)) {
                return StateGraph.END;
            }
            if (pendingNodeIds.contains(candidate)) {
                return candidate;
            }
        }
        return linearNextId;
    }

    private record ConditionalRoute(String conditionField, String whenEquals, String targetNodeId) {
    }

    private record NodeRoutingPlan(List<ConditionalRoute> conditionalRoutes, String defaultNextId) {
    }

    private Map<String, Object> extractWorkflowState(OverAllState overAllState) {
        Map<String, Object> copy = new LinkedHashMap<>();
        Object raw = overAllState.value(KEY_WORKFLOW_STATE).orElse(null);
        if (raw instanceof Map<?, ?> map) {
            map.forEach((k, v) -> copy.put(String.valueOf(k), v));
        }
        return copy;
    }

    private int extractInt(Object raw) {
        if (raw instanceof Number num) {
            return num.intValue();
        }
        try {
            return raw == null ? 0 : Integer.parseInt(String.valueOf(raw));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
