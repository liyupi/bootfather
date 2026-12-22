package com.bootfather.core.ai.agent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.bootfather.core.ai.agent.domain.AiWorkflowCheckpointEntity;
import com.bootfather.core.ai.agent.domain.AiWorkflowDefEntity;
import com.bootfather.core.ai.agent.domain.AiWorkflowRunEntity;
import com.bootfather.core.ai.agent.mapper.AiWorkflowCheckpointMapper;
import com.bootfather.core.ai.agent.mapper.AiWorkflowDefMapper;
import com.bootfather.core.ai.agent.mapper.AiWorkflowRunMapper;
import com.bootfather.core.ai.agent.model.AgentGraphExecutionOutcome;
import com.bootfather.core.ai.agent.model.AgentGraphNode;
import com.bootfather.core.ai.agent.model.AgentGraphPlan;
import com.bootfather.core.ai.agent.model.AgentGraphStepResult;
import com.bootfather.core.ai.agent.seam.AgentGraphEngineSeam;
import com.bootfather.core.ai.guard.AiGuardContext;
import com.bootfather.core.ai.guard.PiiRedactionGuard;
import com.bootfather.core.ai.guard.PromptInjectionGuard;
import com.bootfather.core.ai.mcp.model.McpToolInvokeResult;
import com.bootfather.core.ai.mcp.service.McpService;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.service.RagService;
import com.bootfather.core.ai.service.AiGatewayService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.tenant.context.TenantContext;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Agent 状态图工作流编排与 Checkpoint 持久化恢复服务。
 *
 * <p>通过纯领域接口 {@link AgentGraphEngineSeam} 委托底层状态图执行引擎（默认由防腐适配器层的
 * {@code SpringAiAlibabaGraphEngine} 履约），并在每个节点完成后将完整状态快照落库至
 * {@code bf_ai_workflow_checkpoint}，支持人工审批闸门暂停与无重复执行的精准断点恢复。</p>
 */
@Service
public class AgentWorkflowService {

    private static final String STATUS_RUNNING = "RUNNING";
    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_PAUSED_CHECKPOINT = "PAUSED_CHECKPOINT";
    private static final String STATUS_FAILED = "FAILED";

    private static final Set<String> ALLOWED_NODE_TYPES = Set.of(
            "GUARD_CHECK",
            "RAG_ENRICH",
            "MCP_TOOL",
            "HUMAN_APPROVAL",
            "LLM_SYNTHESIZE"
    );

    /**
     * 禁止外部通过 {@code initialContext} 或 {@code statePatch} 覆盖的内部安全/审批状态键。
     */
    private static final Set<String> PROTECTED_STATE_KEYS = Set.of(
            "inputPrompt",
            "sanitizedPrompt",
            "ragContext",
            "ragHitsCount",
            "ragVectorEngine",
            "guardPassed",
            "guardBlocked",
            "guardSummary",
            "piiRedactedCount",
            "initialPiiRedactedCount",
            "approved",
            "autoApprove",
            "approvedBy",
            "approvedNodeId",
            "lastApprovedNodeId",
            "awaitingHumanApproval",
            "assignedApproverIds",
            "approverUserIds",
            "approvers",
            "assigneeId",
            "approverRole",
            "approverRoles",
            "systemPrompt",
            "providerCode",
            "modelName",
            "executedOrder",
            "resumedNodes",
            "pausedAtNode",
            "finalOutput",
            "llmProviderCode",
            "llmModelName",
            "llmEventLogId",
            "approvalComment",
            "additionalInput",
            "pausedAt",
            "lastNote",
            "lastMcpTool",
            "interruptAtNode"
    );

    /**
     * 恢复阶段 {@code statePatch} 严格白名单键集合，防止任意状态键注入篡改上下文或绕过护栏。
     */
    private static final Set<String> ALLOWED_STATE_PATCH_KEYS = Set.of(
            "userNote",
            "reviewNote",
            "ticketRef",
            "hitlInstanceNo",
            "hitlStatus",
            "severity",
            "priority",
            "decision",
            "route",
            "branch",
            "riskLevel",
            "extraContext",
            "metadata"
    );

    private static final TypeReference<List<AgentGraphNode>> NODE_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final AiWorkflowDefMapper defMapper;
    private final AiWorkflowRunMapper runMapper;
    private final AiWorkflowCheckpointMapper checkpointMapper;
    private final AgentGraphEngineSeam graphEngine;
    private final PromptInjectionGuard promptInjectionGuard;
    private final PiiRedactionGuard piiRedactionGuard;
    private final RagService ragService;
    private final McpService mcpService;
    private final AiGatewayService aiGatewayService;
    private final ObjectMapper objectMapper;
    private final IdentityDirectorySeam identityDirectorySeam;

    @Autowired
    public AgentWorkflowService(AiWorkflowDefMapper defMapper,
                                AiWorkflowRunMapper runMapper,
                                AiWorkflowCheckpointMapper checkpointMapper,
                                AgentGraphEngineSeam graphEngine,
                                PromptInjectionGuard promptInjectionGuard,
                                PiiRedactionGuard piiRedactionGuard,
                                RagService ragService,
                                McpService mcpService,
                                AiGatewayService aiGatewayService,
                                ObjectMapper objectMapper,
                                ObjectProvider<IdentityDirectorySeam> identityDirectorySeamProvider) {
        this(defMapper, runMapper, checkpointMapper, graphEngine, promptInjectionGuard,
                piiRedactionGuard, ragService, mcpService, aiGatewayService, objectMapper,
                identityDirectorySeamProvider == null ? null : identityDirectorySeamProvider.getIfAvailable());
    }

    public AgentWorkflowService(AiWorkflowDefMapper defMapper,
                                AiWorkflowRunMapper runMapper,
                                AiWorkflowCheckpointMapper checkpointMapper,
                                AgentGraphEngineSeam graphEngine,
                                PromptInjectionGuard promptInjectionGuard,
                                PiiRedactionGuard piiRedactionGuard,
                                RagService ragService,
                                McpService mcpService,
                                AiGatewayService aiGatewayService,
                                ObjectMapper objectMapper) {
        this(defMapper, runMapper, checkpointMapper, graphEngine, promptInjectionGuard,
                piiRedactionGuard, ragService, mcpService, aiGatewayService, objectMapper, (IdentityDirectorySeam) null);
    }

    public AgentWorkflowService(AiWorkflowDefMapper defMapper,
                                AiWorkflowRunMapper runMapper,
                                AiWorkflowCheckpointMapper checkpointMapper,
                                AgentGraphEngineSeam graphEngine,
                                PromptInjectionGuard promptInjectionGuard,
                                PiiRedactionGuard piiRedactionGuard,
                                RagService ragService,
                                McpService mcpService,
                                AiGatewayService aiGatewayService,
                                ObjectMapper objectMapper,
                                IdentityDirectorySeam identityDirectorySeam) {
        this.defMapper = defMapper;
        this.runMapper = runMapper;
        this.checkpointMapper = checkpointMapper;
        this.graphEngine = graphEngine;
        this.promptInjectionGuard = promptInjectionGuard;
        this.piiRedactionGuard = piiRedactionGuard;
        this.ragService = ragService;
        this.mcpService = mcpService;
        this.aiGatewayService = aiGatewayService;
        this.objectMapper = objectMapper;
        this.identityDirectorySeam = identityDirectorySeam;
    }

    /**
     * 查询当前租户全部工作流定义。
     *
     * @return 工作流定义视图列表
     */
    public List<WorkflowDefView> listWorkflows() {
        return defMapper.selectList(new LambdaQueryWrapper<AiWorkflowDefEntity>()
                        .orderByAsc(AiWorkflowDefEntity::getId))
                .stream()
                .map(this::toDefView)
                .toList();
    }

    /**
     * 新建 Agent 工作流定义。
     *
     * @param command 保存命令
     * @return 新建工作流定义视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowDefView createWorkflow(SaveWorkflowCommand command) {
        String code = requireTrimmed(command.workflowCode(), "workflowCode 不能为空");
        String name = requireTrimmed(command.workflowName(), "workflowName 不能为空");
        List<AgentGraphNode> resolvedNodes = resolveCommandNodes(command);
        validateNodes(resolvedNodes);

        Long dup = defMapper.selectCount(new LambdaQueryWrapper<AiWorkflowDefEntity>()
                .eq(AiWorkflowDefEntity::getWorkflowCode, code));
        if (dup != null && dup > 0L) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "工作流编码已存在: " + code);
        }

        AiWorkflowDefEntity entity = new AiWorkflowDefEntity();
        entity.setWorkflowCode(code);
        entity.setWorkflowName(name);
        entity.setDescription(command.description() == null ? "" : command.description().trim());
        entity.setNodesJson(serializeJson(resolvedNodes));
        entity.setMaxSteps(normalizeMaxSteps(command.maxSteps()));
        entity.setDefaultProviderCode(command.defaultProviderCode() == null ? "" : command.defaultProviderCode().trim());
        entity.setStatus(normalizeStatus(command.status()));
        defMapper.insert(entity);
        return toDefView(entity);
    }

    /**
     * 更新指定 Agent 工作流定义。
     *
     * @param id      工作流定义主键
     * @param command 更新命令
     * @return 更新后视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowDefView updateWorkflow(Long id, SaveWorkflowCommand command) {
        AiWorkflowDefEntity entity = requireWorkflowDef(id);
        if (command.workflowName() != null && !command.workflowName().isBlank()) {
            entity.setWorkflowName(command.workflowName().trim());
        }
        if (command.description() != null) {
            entity.setDescription(command.description().trim());
        }
        List<AgentGraphNode> resolvedNodes = resolveCommandNodes(command);
        if (!resolvedNodes.isEmpty()) {
            validateNodes(resolvedNodes);
            entity.setNodesJson(serializeJson(resolvedNodes));
        }
        if (command.maxSteps() != null) {
            entity.setMaxSteps(normalizeMaxSteps(command.maxSteps()));
        }
        if (command.defaultProviderCode() != null) {
            entity.setDefaultProviderCode(command.defaultProviderCode().trim());
        }
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status()));
        }
        defMapper.updateById(entity);
        return toDefView(entity);
    }

    /**
     * 逻辑删除指定工作流定义。
     *
     * @param id 工作流定义主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteWorkflow(Long id) {
        AiWorkflowDefEntity entity = requireWorkflowDef(id);
        defMapper.deleteById(entity.getId());
    }

    /**
     * 启动一次新的 Agent 状态图工作流运行，并在每个节点完成后落库 Checkpoint。
     *
     * <p>若命中 {@code HUMAN_APPROVAL} 节点（且未开启 {@code autoApprove=true}）或命中
     * {@code interruptAtNode}，工作流会安全暂停在 {@code PAUSED_CHECKPOINT} 状态，
     * 供后续调用 {@link #resumeRun} 零重复继续执行。</p>
     *
     * @param subject    当前认证主体
     * @param workflowId 工作流定义主键
     * @param command    启动运行参数
     * @return 工作流运行实例详情（含持久化 Checkpoint 列表）
     */
    public WorkflowRunView startRun(AuthSubject subject, Long workflowId, StartWorkflowRunCommand command) {
        AiWorkflowDefEntity def = requireWorkflowDef(workflowId);
        if (!"ACTIVE".equalsIgnoreCase(def.getStatus())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "工作流当前未启用: " + def.getWorkflowCode());
        }
        boolean requestedAutoApprove = command != null && Boolean.TRUE.equals(command.autoApprove());
        if (requestedAutoApprove && !hasWorkflowWritePrivilege(subject)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "当前用户无权开启 autoApprove 自动审批（需 ai:workflow:write 或平台超级管理员权限）");
        }
        String rawPrompt = (command == null || command.inputPrompt() == null || command.inputPrompt().isBlank())
                ? "执行企业级标准工作流研判任务" : command.inputPrompt().trim();
        // 在落库与写入 initialState 前先对原始输入执行 PII 脱敏，确保明文隐私永不进入 Checkpoint 快照；
        // 同时保留前置脱敏计数供 GUARD_CHECK 节点准确上报 piiRedactedCount。
        PiiRedactionGuard.RedactionResult preRedaction = piiRedactionGuard.redactText(rawPrompt);
        String redactedPrompt = preRedaction.text();

        List<AgentGraphNode> nodes = parseNodes(def.getNodesJson());
        Map<String, AgentGraphNode> nodeIndex = indexNodes(nodes);
        String runId = "run-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String resolvedProvider = resolveProviderCode(command == null ? null : command.providerCode(),
                def.getDefaultProviderCode());
        String resolvedModel = command != null && command.modelName() != null ? command.modelName().trim() : "";
        Long tenantId = resolveTenantId(subject);
        LocalDateTime now = LocalDateTime.now();

        AiWorkflowRunEntity run = new AiWorkflowRunEntity();
        run.setTenantId(tenantId);
        run.setRunId(runId);
        run.setWorkflowId(def.getId());
        run.setWorkflowCode(def.getWorkflowCode());
        run.setWorkflowName(def.getWorkflowName());
        run.setEngineName(graphEngine.engineName());
        run.setStatus(STATUS_RUNNING);
        run.setCurrentNodeId(nodes.isEmpty() ? "" : nodes.get(0).nodeId());
        run.setStepsExecuted(0);
        run.setInputPrompt(redactedPrompt);
        run.setOutputSummary("");
        run.setFinalStateJson("{}");
        run.setProviderCode(resolvedProvider);
        run.setModelName(resolvedModel);
        run.setTriggeredByUserId(subject == null || subject.userId() == null ? 0L : subject.userId());
        run.setTriggeredByUsername(subject == null ? "system" : subject.username());
        run.setDepartmentId(subject == null || subject.departmentId() == null ? 0L : subject.departmentId());
        run.setStartedAt(now);
        runMapper.insert(run);

        Map<String, Object> initialState = new LinkedHashMap<>();
        if (command != null && command.initialContext() != null && !command.initialContext().isEmpty()) {
            applySanitizedInitialContext(subject, command.initialContext(), initialState);
        }
        initialState.put("inputPrompt", redactedPrompt);
        initialState.put("sanitizedPrompt", redactedPrompt);
        initialState.put("initialPiiRedactedCount", preRedaction.redactedCount());
        initialState.put("providerCode", resolvedProvider);
        initialState.put("modelName", resolvedModel);
        initialState.put("autoApprove", requestedAutoApprove);
        initialState.put("interruptAtNode", command != null && command.interruptAtNode() != null
                ? command.interruptAtNode().trim() : "");
        initialState.put("approved", false);
        initialState.put("approvedNodeId", "");
        initialState.put("executedOrder", new ArrayList<String>());
        initialState.put("resumedNodes", new ArrayList<String>());

        AgentGraphPlan plan = new AgentGraphPlan(
                def.getId(),
                def.getWorkflowCode(),
                runId,
                nodes,
                normalizeMaxSteps(def.getMaxSteps())
        );

        AtomicInteger stepSeq = new AtomicInteger(0);
        AgentGraphExecutionOutcome outcome;
        java.util.concurrent.atomic.AtomicReference<String> lastAttemptedNodeId =
                new java.util.concurrent.atomic.AtomicReference<>(run.getCurrentNodeId());
        java.util.concurrent.atomic.AtomicReference<Map<String, Object>> latestStateRef =
                new java.util.concurrent.atomic.AtomicReference<>(initialState);
        AtomicInteger completedCount = new AtomicInteger(0);
        try {
            outcome = graphEngine.execute(
                    plan,
                    initialState,
                    Collections.emptySet(),
                    (node, state) -> {
                        if (node != null && node.nodeId() != null) {
                            lastAttemptedNodeId.set(node.nodeId());
                        }
                        latestStateRef.set(state);
                        return executeNode(subject, node, state);
                    },
                    (completedNodeId, snapshot) -> {
                        lastAttemptedNodeId.set(completedNodeId);
                        latestStateRef.set(snapshot);
                        completedCount.incrementAndGet();
                        persistCheckpoint(
                                tenantId,
                                runId,
                                def.getId(),
                                stepSeq.incrementAndGet(),
                                nodeIndex.get(completedNodeId),
                                completedNodeId,
                                STATUS_COMPLETED,
                                snapshot,
                                extractLastNote(snapshot, "节点执行完成")
                        );
                    }
            );
        } catch (RuntimeException ex) {
            String failedNodeId = lastAttemptedNodeId.get();
            run.setCurrentNodeId(failedNodeId == null ? "" : failedNodeId);
            run.setStepsExecuted(completedCount.get());
            markRunFailedSafely(run, def.getId(), tenantId, stepSeq.incrementAndGet(),
                    nodeIndex.get(failedNodeId), latestStateRef.get(), ex);
            throw ex;
        }

        if (STATUS_PAUSED_CHECKPOINT.equals(outcome.finalStatus()) || STATUS_FAILED.equals(outcome.finalStatus())) {
            persistCheckpoint(
                    tenantId,
                    runId,
                    def.getId(),
                    stepSeq.incrementAndGet(),
                    nodeIndex.get(outcome.currentNodeId()),
                    outcome.currentNodeId(),
                    outcome.finalStatus(),
                    outcome.finalState(),
                    outcome.outputSummary()
            );
        }

        run.setStatus(outcome.finalStatus());
        run.setCurrentNodeId(outcome.currentNodeId());
        run.setStepsExecuted(outcome.stepsExecuted());
        run.setOutputSummary(outcome.outputSummary() == null ? "" : outcome.outputSummary());
        run.setFinalStateJson(serializeJson(outcome.finalState()));
        if (STATUS_COMPLETED.equals(outcome.finalStatus()) || STATUS_FAILED.equals(outcome.finalStatus())) {
            run.setCompletedAt(LocalDateTime.now());
        }
        runMapper.updateById(run);

        return toRunView(run, loadCheckpointEntities(runId));
    }

    /**
     * 从数据库持久化的最新 Checkpoint 断点恢复处于 {@code PAUSED_CHECKPOINT} 状态的工作流实例。
     *
     * <p>为何从 {@code bf_ai_workflow_checkpoint} 精准重建 {@code completedNodeIds}：
     * 即使服务进程重启，也可依据数据库持久化记录跳过全部已完成节点，保证幂等且绝不重复调用前置节点。</p>
     *
     * @param subject 当前认证主体
     * @param runId   运行实例编号
     * @param command 审批意见与补充输入参数
     * @return 恢复执行后的运行实例详情
     */
    public WorkflowRunView resumeRun(AuthSubject subject, String runId, ResumeWorkflowRunCommand command) {
        return resumeRunInternal(subject, runId, command, false);
    }

    /**
     * 专供外部审批流（如 {@code WorkflowHighRiskToolApprovalAdapter}）在审批通过后以原申请人上下文自动恢复
     * 暂停工作流的内部契约入口：允许绕过“发起人不得自批 HUMAN_APPROVAL”限制，仍严格执行原子 CAS 抢占与状态护栏。
     *
     * @param applicantSubject 原运行发起人主体
     * @param runId            运行实例编号
     * @param command          恢复载荷
     * @return 恢复执行后的运行实例详情
     */
    public WorkflowRunView resumeRunAfterExternalApproval(AuthSubject applicantSubject,
                                                          String runId,
                                                          ResumeWorkflowRunCommand command) {
        return resumeRunInternal(applicantSubject, runId, command, true);
    }

    private WorkflowRunView resumeRunInternal(AuthSubject subject,
                                              String runId,
                                              ResumeWorkflowRunCommand command,
                                              boolean externallyApproved) {
        AiWorkflowRunEntity run = requireRun(runId);
        if (!STATUS_PAUSED_CHECKPOINT.equals(run.getStatus())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "当前工作流运行状态不可恢复（仅允许 PAUSED_CHECKPOINT）: " + run.getStatus());
        }

        AiWorkflowDefEntity def = requireWorkflowDef(run.getWorkflowId());
        List<AgentGraphNode> nodes = parseNodes(def.getNodesJson());
        Map<String, AgentGraphNode> nodeIndex = indexNodes(nodes);
        List<AiWorkflowCheckpointEntity> existingCheckpoints = loadCheckpointEntities(runId);

        Set<String> completedNodeIds = new LinkedHashSet<>();
        int lastStepIndex = 0;
        String latestStateJson = run.getFinalStateJson();
        for (AiWorkflowCheckpointEntity cp : existingCheckpoints) {
            if (cp.getStepIndex() != null && cp.getStepIndex() > lastStepIndex) {
                lastStepIndex = cp.getStepIndex();
            }
            if (STATUS_COMPLETED.equalsIgnoreCase(cp.getCheckpointStatus())) {
                completedNodeIds.add(cp.getNodeId());
            }
            if (cp.getStateJson() != null && !cp.getStateJson().isBlank()) {
                latestStateJson = cp.getStateJson();
            }
        }

        Map<String, Object> resumedState = parseStateMap(latestStateJson);
        AgentGraphNode pausedNode = nodeIndex.get(run.getCurrentNodeId());
        if (!externallyApproved) {
            assertCanResumeRun(subject, run, resumedState, pausedNode);
        }
        Long tenantId = resolveTenantId(subject);
        String rawComment = command != null && command.approvalComment() != null
                ? command.approvalComment().trim() : "";
        String comment = rawComment.isBlank() ? "" : guardAndRedactUserText(subject, rawComment);

        // Explicit rejection terminates run cleanly without executing downstream nodes
        if (command != null && Boolean.FALSE.equals(command.approved())) {
            // 原子 CAS 抢占 PAUSED_CHECKPOINT -> RUNNING，杜绝双击或双审批人并发重入
            claimPausedRunOrConflict(run);
            String rejectSummary = comment.isBlank() ? "人工审批未通过，工作流已终止" : "人工审批拒绝: " + comment;
            resumedState.put("approved", false);
            resumedState.put("approvedNodeId", "");
            resumedState.put("approvedBy", subject == null ? "system" : subject.username());
            resumedState.put("approvalComment", comment);
            persistCheckpoint(
                    tenantId,
                    runId,
                    def.getId(),
                    lastStepIndex + 1,
                    pausedNode,
                    run.getCurrentNodeId(),
                    STATUS_FAILED,
                    resumedState,
                    rejectSummary
            );
            run.setStatus(STATUS_FAILED);
            run.setOutputSummary(rejectSummary);
            run.setFinalStateJson(serializeJson(resumedState));
            run.setCompletedAt(LocalDateTime.now());
            runMapper.updateById(run);
            return toRunView(run, loadCheckpointEntities(runId));
        }

        // 先完成全部输入护栏与 statePatch 白名单校验，再原子 CAS 抢占 PAUSED_CHECKPOINT -> RUNNING，
        // 避免非法参数或注入拦截导致运行实例残留为 RUNNING 状态
        String pausedNodeId = run.getCurrentNodeId() == null ? "" : run.getCurrentNodeId().trim();
        resumedState.put("approved", true);
        resumedState.put("approvedNodeId", pausedNodeId);
        resumedState.put("approvedBy", subject == null ? "system" : subject.username());
        // 无条件覆写审批意见与补充输入（为空时清空旧值），避免上一审批闸门或外部注入的残留内容串入下游节点
        resumedState.put("approvalComment", comment);
        String cleanAdditional = (command != null && command.additionalInput() != null && !command.additionalInput().isBlank())
                ? guardAndRedactUserText(subject, command.additionalInput().trim())
                : "";
        resumedState.put("additionalInput", cleanAdditional);
        if (command != null && command.statePatch() != null && !command.statePatch().isEmpty()) {
            applyAllowlistedStatePatch(subject, command.statePatch(), resumedState);
        }
        // 先解析原发起人执行上下文再执行 RUNNING CAS，防止发起人已停用/租户失配抛异常时将实例永久锁死在 RUNNING 状态
        // 严防混淆代理人提权：下游节点（RAG_ENRICH / MCP_TOOL / LLM_SYNTHESIZE）必须以原发起人权限上下文执行，
        // 绝不使用高权限审批人的 AuthSubject 替低权限发起人召回机密知识库或调用特权工具
        AuthSubject executionSubject = resolveExecutionSubjectForResume(subject, run, tenantId);
        claimPausedRunOrConflict(run);

        List<String> resumedNodes = extractStringList(resumedState.get("resumedNodes"));
        if (!pausedNodeId.isBlank() && !resumedNodes.contains(pausedNodeId)) {
            resumedNodes.add(pausedNodeId);
        }
        resumedState.put("resumedNodes", resumedNodes);
        if (!pausedNodeId.isBlank()) {
            resumedState.put(AgentGraphEngineSeam.STATE_KEY_RESUME_FROM_NODE, pausedNodeId);
        }
        int priorSteps = run.getStepsExecuted() == null ? 0 : run.getStepsExecuted();
        resumedState.put(AgentGraphEngineSeam.STATE_KEY_PRIOR_STEPS, priorSteps);

        AgentGraphPlan plan = new AgentGraphPlan(
                def.getId(),
                def.getWorkflowCode(),
                runId,
                nodes,
                normalizeMaxSteps(def.getMaxSteps())
        );

        AtomicInteger stepSeq = new AtomicInteger(lastStepIndex);
        java.util.concurrent.atomic.AtomicReference<String> lastAttemptedNodeId =
                new java.util.concurrent.atomic.AtomicReference<>(pausedNodeId);
        java.util.concurrent.atomic.AtomicReference<Map<String, Object>> latestStateRef =
                new java.util.concurrent.atomic.AtomicReference<>(resumedState);
        AtomicInteger resumedSteps = new AtomicInteger(priorSteps);
        AgentGraphExecutionOutcome outcome;
        try {
            outcome = graphEngine.execute(
                    plan,
                    resumedState,
                    completedNodeIds,
                    (node, state) -> {
                        if (node != null && node.nodeId() != null) {
                            lastAttemptedNodeId.set(node.nodeId());
                        }
                        latestStateRef.set(state);
                        return executeNode(executionSubject, node, state);
                    },
                    (completedNodeId, snapshot) -> {
                        lastAttemptedNodeId.set(completedNodeId);
                        latestStateRef.set(snapshot);
                        resumedSteps.incrementAndGet();
                        persistCheckpoint(
                                tenantId,
                                runId,
                                def.getId(),
                                stepSeq.incrementAndGet(),
                                nodeIndex.get(completedNodeId),
                                completedNodeId,
                                STATUS_COMPLETED,
                                snapshot,
                                extractLastNote(snapshot, "节点恢复执行完成")
                        );
                    }
            );
        } catch (RuntimeException ex) {
            String failedNodeId = lastAttemptedNodeId.get();
            run.setCurrentNodeId(failedNodeId == null ? "" : failedNodeId);
            run.setStepsExecuted(resumedSteps.get());
            markRunFailedSafely(run, def.getId(), tenantId, stepSeq.incrementAndGet(),
                    nodeIndex.get(failedNodeId), latestStateRef.get(), ex);
            throw ex;
        }

        if (STATUS_PAUSED_CHECKPOINT.equals(outcome.finalStatus()) || STATUS_FAILED.equals(outcome.finalStatus())) {
            persistCheckpoint(
                    tenantId,
                    runId,
                    def.getId(),
                    stepSeq.incrementAndGet(),
                    nodeIndex.get(outcome.currentNodeId()),
                    outcome.currentNodeId(),
                    outcome.finalStatus(),
                    outcome.finalState(),
                    outcome.outputSummary()
            );
        }

        int prevSteps = run.getStepsExecuted() == null ? 0 : run.getStepsExecuted();
        run.setStatus(outcome.finalStatus());
        run.setCurrentNodeId(outcome.currentNodeId());
        run.setStepsExecuted(prevSteps + outcome.stepsExecuted());
        run.setOutputSummary(outcome.outputSummary() == null ? "" : outcome.outputSummary());
        run.setFinalStateJson(serializeJson(outcome.finalState()));
        if (STATUS_COMPLETED.equals(outcome.finalStatus()) || STATUS_FAILED.equals(outcome.finalStatus())) {
            run.setCompletedAt(LocalDateTime.now());
        }
        runMapper.updateById(run);

        return toRunView(run, loadCheckpointEntities(runId));
    }

    /**
     * 查询工作流运行历史记录列表（按启动时间倒序，非管理员仅可见本人发起的运行实例，防跨用户泄漏 RAG 机密上下文）。
     *
     * @param subject    当前认证主体
     * @param workflowId 可选工作流定义过滤 ID
     * @return 运行实例摘要列表
     */
    public List<WorkflowRunView> listRuns(AuthSubject subject, Long workflowId) {
        LambdaQueryWrapper<AiWorkflowRunEntity> wrapper = new LambdaQueryWrapper<>();
        if (workflowId != null) {
            wrapper.eq(AiWorkflowRunEntity::getWorkflowId, workflowId);
        }
        if (subject != null && !hasWorkflowWritePrivilege(subject)) {
            wrapper.eq(AiWorkflowRunEntity::getTriggeredByUserId, subject.userId() == null ? -1L : subject.userId());
        }
        wrapper.orderByDesc(AiWorkflowRunEntity::getStartedAt, AiWorkflowRunEntity::getId);
        return runMapper.selectList(wrapper).stream()
                .map(run -> toRunView(run, List.of()))
                .toList();
    }

    /**
     * 向后兼容重载：无显式主体时委托列表查询。
     */
    public List<WorkflowRunView> listRuns(Long workflowId) {
        return listRuns(null, workflowId);
    }

    /**
     * 查询单个运行实例详情（附带全部持久化 Checkpoint 时间线与访问归属校验）。
     *
     * @param subject 当前认证主体
     * @param runId   运行编号
     * @return 运行实例详情视图
     */
    public WorkflowRunView getRun(AuthSubject subject, String runId) {
        AiWorkflowRunEntity run = requireRun(runId);
        assertCanViewRun(subject, run);
        return toRunView(run, loadCheckpointEntities(runId));
    }

    /**
     * 向后兼容重载：无显式主体时查询运行详情。
     */
    public WorkflowRunView getRun(String runId) {
        return getRun(null, runId);
    }

    /**
     * 查询指定运行实例的全部持久化 Checkpoint 轨迹（强制校验归属权限防跨用户 RAG 机密泄漏）。
     *
     * @param subject 当前认证主体
     * @param runId   运行编号
     * @return Checkpoint 列表（按步号升序）
     */
    public List<WorkflowCheckpointView> listCheckpoints(AuthSubject subject, String runId) {
        AiWorkflowRunEntity run = requireRun(runId);
        assertCanViewRun(subject, run);
        return loadCheckpointEntities(runId).stream()
                .map(this::toCheckpointView)
                .toList();
    }

    /**
     * 向后兼容重载：无显式主体时查询 Checkpoint 轨迹。
     */
    public List<WorkflowCheckpointView> listCheckpoints(String runId) {
        return listCheckpoints(null, runId);
    }

    private AgentGraphStepResult executeNode(AuthSubject subject,
                                             AgentGraphNode node,
                                             Map<String, Object> state) {
        boolean autoApprove = Boolean.TRUE.equals(state.get("autoApprove"));
        String interruptAtNode = stringValue(state.get("interruptAtNode"));
        List<String> resumedNodes = extractStringList(state.get("resumedNodes"));
        boolean alreadyResumed = resumedNodes.contains(node.nodeId());

        // Check generic interruptBefore / explicit interruptAtNode pause point
        boolean isHumanApproval = "HUMAN_APPROVAL".equalsIgnoreCase(node.nodeType());
        if (!isHumanApproval && !autoApprove && !alreadyResumed
                && (node.interruptBefore() || node.nodeId().equals(interruptAtNode))) {
            String note = "工作流已按配置在节点 [" + node.nodeName() + "] 暂停检查点，等待恢复执行";
            Map<String, Object> patch = new LinkedHashMap<>();
            patch.put("pausedAtNode", node.nodeId());
            patch.put("lastNote", note);
            return new AgentGraphStepResult(node.nodeId(), STATUS_PAUSED_CHECKPOINT, patch, note);
        }

        String nodeType = node.nodeType() == null ? "" : node.nodeType().trim().toUpperCase(Locale.ROOT);
        return switch (nodeType) {
            case "GUARD_CHECK" -> executeGuardCheckNode(subject, node, state);
            case "RAG_ENRICH" -> executeRagEnrichNode(subject, node, state);
            case "MCP_TOOL" -> executeMcpToolNode(subject, node, state);
            case "HUMAN_APPROVAL" -> executeHumanApprovalNode(node, state, autoApprove, alreadyResumed);
            case "LLM_SYNTHESIZE" -> executeLlmSynthesizeNode(subject, node, state);
            default -> {
                String msg = "不支持的工作流节点类型: " + node.nodeType();
                yield new AgentGraphStepResult(node.nodeId(), STATUS_FAILED, Map.of("lastNote", msg), msg);
            }
        };
    }

    private AgentGraphStepResult executeGuardCheckNode(AuthSubject subject,
                                                       AgentGraphNode node,
                                                       Map<String, Object> state) {
        String prompt = stringValue(state.get("inputPrompt"));
        AiGuardContext ctx = new AiGuardContext();
        ctx.setTenantId(resolveTenantId(subject));
        ctx.setDepartmentId(subject == null || subject.departmentId() == null ? 0L : subject.departmentId());
        ctx.setUserId(subject == null ? 0L : subject.userId());
        ctx.setUsername(subject == null ? "system" : subject.username());
        ctx.setOriginalPrompt(prompt);
        ctx.setSanitizedPrompt(prompt);

        int initialPiiCount = state.get("initialPiiRedactedCount") instanceof Number n ? n.intValue() : 0;
        if (initialPiiCount > 0) {
            ctx.incrementPiiRedactedCount(initialPiiCount);
        }
        try {
            promptInjectionGuard.preExecute(ctx);
            piiRedactionGuard.preExecute(ctx);
        } catch (BootFatherException ex) {
            Map<String, Object> patch = new LinkedHashMap<>();
            patch.put("guardPassed", false);
            patch.put("guardSummary", ctx.guardSummary());
            patch.put("lastNote", ex.getMessage());
            return new AgentGraphStepResult(node.nodeId(), STATUS_FAILED, patch, ex.getMessage());
        }

        String guardSummary = ctx.guardSummary();
        if (ctx.getPiiRedactedCount() > 0 && guardSummary.contains("PII_REDACTION:CLEAN")) {
            guardSummary = guardSummary.replace(
                    "PII_REDACTION:CLEAN", "PII_REDACTION:REDACTED(" + ctx.getPiiRedactedCount() + ")");
        }
        List<String> executedOrder = appendExecutedNode(state, node.nodeId());
        String note = "安全护栏校验通过 (" + guardSummary + ")";
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("guardPassed", true);
        patch.put("sanitizedPrompt", ctx.getSanitizedPrompt());
        patch.put("piiRedactedCount", ctx.getPiiRedactedCount());
        patch.put("guardSummary", guardSummary);
        patch.put("executedOrder", executedOrder);
        patch.put("lastNote", note);
        return new AgentGraphStepResult(node.nodeId(), STATUS_COMPLETED, patch, note);
    }

    private AgentGraphStepResult executeRagEnrichNode(AuthSubject subject,
                                                      AgentGraphNode node,
                                                      Map<String, Object> state) {
        String query = stringValue(state.get("sanitizedPrompt"));
        if (query.isBlank()) {
            query = stringValue(state.get("inputPrompt"));
        }
        int topK = extractIntConfig(node.config(), "topK", 3);
        RagService.RagSearchResponse searchResp = ragService.search(
                subject, new RagService.RagSearchRequest(query, null, topK));
        List<RagSearchHit> hits = searchResp.hits() == null ? List.of() : searchResp.hits();

        StringBuilder ctxBuilder = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) {
            RagSearchHit hit = hits.get(i);
            String snippet = truncate(hit.content(), 240);
            if (piiRedactionGuard != null && !snippet.isBlank()) {
                snippet = piiRedactionGuard.redactText(snippet).text();
            }
            ctxBuilder.append('[').append(i + 1).append("] 《")
                    .append(hit.documentTitle())
                    .append("》: ")
                    .append(snippet)
                    .append('\n');
        }

        List<String> executedOrder = appendExecutedNode(state, node.nodeId());
        String note = "权限知识库检索完成（引擎=" + searchResp.vectorEngine() + "，命中=" + hits.size() + "条）";
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("ragVectorEngine", searchResp.vectorEngine());
        patch.put("ragHitsCount", hits.size());
        patch.put("ragContext", ctxBuilder.toString());
        patch.put("executedOrder", executedOrder);
        patch.put("lastNote", note);
        return new AgentGraphStepResult(node.nodeId(), STATUS_COMPLETED, patch, note);
    }

    private AgentGraphStepResult executeMcpToolNode(AuthSubject subject,
                                                    AgentGraphNode node,
                                                    Map<String, Object> state) {
        Map<String, Object> config = node.config() == null ? Map.of() : node.config();
        String toolName = stringValue(config.get("toolName"));
        if (toolName.isBlank()) {
            toolName = "platform.health.summary";
        }
        Map<String, Object> args = Collections.emptyMap();
        if (config.get("arguments") instanceof Map<?, ?> rawArgs) {
            Map<String, Object> copy = new LinkedHashMap<>();
            rawArgs.forEach((k, v) -> copy.put(String.valueOf(k), v));
            args = copy;
        }
        McpToolInvokeResult invoked = mcpService.invokeLocalTool(subject, toolName, args);

        List<String> executedOrder = appendExecutedNode(state, node.nodeId());
        String note = "MCP 工具 [" + toolName + "] 执行完成 (eventLogId=" + invoked.eventLogId() + ")";
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("mcp_" + node.nodeId(), invoked.output());
        patch.put("lastMcpTool", toolName);
        patch.put("executedOrder", executedOrder);
        patch.put("lastNote", note);
        return new AgentGraphStepResult(node.nodeId(), STATUS_COMPLETED, patch, note);
    }

    private AgentGraphStepResult executeHumanApprovalNode(AgentGraphNode node,
                                                          Map<String, Object> state,
                                                          boolean autoApprove,
                                                          boolean alreadyResumed) {
        String approvedNodeId = stringValue(state.get("approvedNodeId"));
        boolean approvedForThisNode = Boolean.TRUE.equals(state.get("approved"))
                && (approvedNodeId.isBlank() ? alreadyResumed : node.nodeId().equals(approvedNodeId));
        if (!autoApprove && !approvedForThisNode) {
            String pauseNote = "工作流已暂停在人工审批节点 [" + node.nodeName() + "]，等待确认后恢复执行";
            Map<String, Object> patch = new LinkedHashMap<>();
            patch.put("pausedAtNode", node.nodeId());
            patch.put("awaitingHumanApproval", true);
            patch.put("approved", false);
            patch.put("approvedNodeId", "");
            patch.put("lastNote", pauseNote);
            return new AgentGraphStepResult(node.nodeId(), STATUS_PAUSED_CHECKPOINT, patch, pauseNote);
        }

        List<String> executedOrder = appendExecutedNode(state, node.nodeId());
        String comment = stringValue(state.get("approvalComment"));
        String note = autoApprove
                ? "节点 [" + node.nodeName() + "] 已自动审批放行"
                : "人工审批已通过" + (comment.isBlank() ? "" : "：" + comment);
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("awaitingHumanApproval", false);
        patch.put("pausedAtNode", "");
        // 消费并清空一次性节点审批放行标记，防止后续第二个 HUMAN_APPROVAL 节点被自动绕过
        patch.put("approved", false);
        patch.put("approvedNodeId", "");
        patch.put("lastApprovedNodeId", node.nodeId());
        patch.put("executedOrder", executedOrder);
        patch.put("lastNote", note);
        return new AgentGraphStepResult(node.nodeId(), STATUS_COMPLETED, patch, note);
    }

    private AgentGraphStepResult executeLlmSynthesizeNode(AuthSubject subject,
                                                          AgentGraphNode node,
                                                          Map<String, Object> state) {
        String sanitizedPrompt = stringValue(state.get("sanitizedPrompt"));
        if (sanitizedPrompt.isBlank()) {
            sanitizedPrompt = stringValue(state.get("inputPrompt"));
        }
        String ragContext = stringValue(state.get("ragContext"));
        String approvalComment = stringValue(state.get("approvalComment"));
        String additionalInput = stringValue(state.get("additionalInput"));
        String providerCode = stringValue(state.get("providerCode"));
        String modelName = stringValue(state.get("modelName"));

        String systemPrompt = node.config() != null && node.config().get("systemPrompt") != null
                ? String.valueOf(node.config().get("systemPrompt"))
                : "你是 BootFather 企业级 Agent 工作流总结专家，请基于前置节点上下文输出结构化最终报告。";

        StringBuilder promptBuilder = new StringBuilder();
        promptBuilder.append("原始脱敏任务：").append(sanitizedPrompt).append('\n');
        if (!ragContext.isBlank()) {
            promptBuilder.append("\n授权知识库检索上下文：\n").append(ragContext);
        }
        if (!approvalComment.isBlank()) {
            promptBuilder.append("\n人工审批意见：").append(approvalComment).append('\n');
        }
        if (!additionalInput.isBlank()) {
            promptBuilder.append("\n恢复阶段补充说明：").append(additionalInput).append('\n');
        }
        promptBuilder.append("\n请综合以上上下文输出最终研判结论与行动建议。");

        AiGatewayService.AiChatReply reply = aiGatewayService.complete(
                subject,
                new AiGatewayService.AiChatRequest(
                        null,
                        promptBuilder.toString(),
                        systemPrompt,
                        providerCode.isBlank() ? null : providerCode,
                        modelName.isBlank() ? null : modelName,
                        null,
                        null
                )
        );

        List<String> executedOrder = appendExecutedNode(state, node.nodeId());
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("finalOutput", reply.content());
        patch.put("llmProviderCode", reply.providerCode());
        patch.put("llmModelName", reply.modelName());
        patch.put("llmEventLogId", reply.eventLogId());
        patch.put("executedOrder", executedOrder);
        patch.put("lastNote", truncate(reply.content(), 480));
        return new AgentGraphStepResult(node.nodeId(), STATUS_COMPLETED, patch, reply.content());
    }

    private void persistCheckpoint(Long tenantId,
                                   String runId,
                                   Long workflowId,
                                   int stepIndex,
                                   AgentGraphNode node,
                                   String nodeId,
                                   String status,
                                   Map<String, Object> state,
                                   String note) {
        AiWorkflowCheckpointEntity cp = new AiWorkflowCheckpointEntity();
        cp.setTenantId(tenantId);
        cp.setRunId(runId);
        cp.setWorkflowId(workflowId);
        cp.setStepIndex(stepIndex);
        cp.setNodeId(nodeId == null ? "" : nodeId);
        cp.setNodeName(node == null ? (nodeId == null ? "" : nodeId) : node.nodeName());
        cp.setNodeType(node == null ? "" : node.nodeType());
        cp.setCheckpointStatus(status);
        cp.setStateJson(serializeJson(state == null ? Map.of() : state));
        cp.setNote(truncate(note, 1000));
        cp.setCreatedAt(LocalDateTime.now());
        checkpointMapper.insert(cp);
    }

    private List<AiWorkflowCheckpointEntity> loadCheckpointEntities(String runId) {
        return checkpointMapper.selectList(new LambdaQueryWrapper<AiWorkflowCheckpointEntity>()
                .eq(AiWorkflowCheckpointEntity::getRunId, runId)
                .orderByAsc(AiWorkflowCheckpointEntity::getStepIndex, AiWorkflowCheckpointEntity::getId));
    }

    private AiWorkflowDefEntity requireWorkflowDef(Long id) {
        AiWorkflowDefEntity entity = defMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "工作流定义不存在: " + id);
        }
        return entity;
    }

    private AiWorkflowRunEntity requireRun(String runId) {
        if (runId == null || runId.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "runId 不能为空");
        }
        AiWorkflowRunEntity run = runMapper.selectOne(new LambdaQueryWrapper<AiWorkflowRunEntity>()
                .eq(AiWorkflowRunEntity::getRunId, runId.trim()));
        if (run == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "工作流运行实例不存在: " + runId);
        }
        return run;
    }

    private void validateNodes(List<AgentGraphNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "工作流至少需要包含 1 个节点");
        }
        Set<String> seenIds = new HashSet<>();
        for (AgentGraphNode node : nodes) {
            if (node == null || node.nodeId() == null || node.nodeId().isBlank()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "节点 nodeId 不能为空");
            }
            if (!seenIds.add(node.nodeId().trim())) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "工作流节点 ID 重复: " + node.nodeId());
            }
            String type = node.nodeType() == null ? "" : node.nodeType().trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_NODE_TYPES.contains(type)) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不支持的节点类型: " + node.nodeType());
            }
        }
    }

    private List<AgentGraphNode> parseNodes(String nodesJson) {
        if (nodesJson == null || nodesJson.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(nodesJson, NODE_LIST_TYPE);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "解析工作流节点定义失败: " + ex.getMessage(), ex);
        }
    }

    private Map<String, Object> parseStateMap(String stateJson) {
        if (stateJson == null || stateJson.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(stateJson, MAP_TYPE);
            return parsed == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parsed);
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }

    private Map<String, AgentGraphNode> indexNodes(List<AgentGraphNode> nodes) {
        Map<String, AgentGraphNode> index = new LinkedHashMap<>();
        for (AgentGraphNode node : nodes) {
            index.put(node.nodeId(), node);
        }
        return index;
    }

    private List<String> appendExecutedNode(Map<String, Object> state, String nodeId) {
        List<String> order = extractStringList(state.get("executedOrder"));
        order.add(nodeId);
        return order;
    }

    private List<String> extractStringList(Object raw) {
        List<String> result = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        return result;
    }

    private int extractIntConfig(Map<String, Object> config, String key, int defaultValue) {
        if (config == null || config.get(key) == null) {
            return defaultValue;
        }
        Object raw = config.get(key);
        if (raw instanceof Number num) {
            return num.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(raw));
        } catch (NumberFormatException ignored) {
            return defaultValue;
        }
    }

    private String extractLastNote(Map<String, Object> state, String fallback) {
        if (state != null && state.get("lastNote") != null) {
            String text = String.valueOf(state.get("lastNote"));
            if (!text.isBlank()) {
                return text;
            }
        }
        return fallback;
    }

    private String resolveProviderCode(String requested, String workflowDefault) {
        if (requested != null && !requested.isBlank()) {
            return requested.trim();
        }
        return workflowDefault == null ? "" : workflowDefault.trim();
    }

    private int normalizeMaxSteps(Integer requested) {
        if (requested == null || requested <= 0) {
            return 10;
        }
        return Math.min(50, Math.max(1, requested));
    }

    private List<AgentGraphNode> resolveCommandNodes(SaveWorkflowCommand command) {
        if (command == null) {
            return List.of();
        }
        if (command.nodes() != null && !command.nodes().isEmpty()) {
            return command.nodes();
        }
        if (command.nodesJson() != null && !command.nodesJson().isBlank()) {
            return parseFlexibleNodesJson(command.nodesJson());
        }
        return List.of();
    }

    private List<AgentGraphNode> parseFlexibleNodesJson(String nodesJson) {
        try {
            JsonNode root = objectMapper.readTree(nodesJson);
            JsonNode arrayNode = root.isArray() ? root : root.path("nodes");
            if (!arrayNode.isArray()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "nodesJson 必须是节点数组或包含 nodes 字段的对象");
            }
            List<AgentGraphNode> parsed = new ArrayList<>();
            for (JsonNode item : arrayNode) {
                String nodeId = firstNonBlank(item, "nodeId", "id");
                String nodeName = firstNonBlank(item, "nodeName", "name");
                if (nodeName.isBlank()) {
                    nodeName = nodeId;
                }
                String nodeType = firstNonBlank(item, "nodeType", "type");
                boolean interruptBefore = item.path("interruptBefore").asBoolean(false)
                        || item.path("requireApproval").asBoolean(false)
                        || "HUMAN_APPROVAL".equalsIgnoreCase(nodeType);
                Map<String, Object> config = new LinkedHashMap<>();
                if (item.has("config") && item.get("config").isObject()) {
                    config.putAll(objectMapper.convertValue(item.get("config"), MAP_TYPE));
                }
                if (item.has("toolName") && !item.get("toolName").isNull()) {
                    config.putIfAbsent("toolName", item.get("toolName").asString(""));
                }
                if (item.has("prompt") && !item.get("prompt").isNull()) {
                    config.putIfAbsent("systemPrompt", item.get("prompt").asString(""));
                }
                parsed.add(new AgentGraphNode(nodeId, nodeName, nodeType, config, interruptBefore));
            }
            return parsed;
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "nodesJson 格式非法: " + ex.getMessage(), ex);
        }
    }

    private String firstNonBlank(JsonNode node, String primaryKey, String fallbackKey) {
        String primary = node.path(primaryKey).asString("");
        if (!primary.isBlank()) {
            return primary.trim();
        }
        String fallback = node.path(fallbackKey).asString("");
        return fallback.trim();
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if ("DISABLED".equals(normalized) || "DRAFT".equals(normalized)) {
            return normalized;
        }
        return "ACTIVE";
    }

    private String requireTrimmed(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    private String stringValue(Object raw) {
        return raw == null ? "" : String.valueOf(raw);
    }

    private String serializeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private void claimPausedRunOrConflict(AiWorkflowRunEntity run) {
        if (run == null || run.getId() == null) {
            return;
        }
        Integer currentVersion = run.getVersion();
        LambdaUpdateWrapper<AiWorkflowRunEntity> cas = new LambdaUpdateWrapper<AiWorkflowRunEntity>()
                .eq(AiWorkflowRunEntity::getId, run.getId())
                .eq(AiWorkflowRunEntity::getStatus, STATUS_PAUSED_CHECKPOINT)
                .set(AiWorkflowRunEntity::getStatus, STATUS_RUNNING);
        if (currentVersion != null) {
            cas.eq(AiWorkflowRunEntity::getVersion, currentVersion)
                    .set(AiWorkflowRunEntity::getVersion, currentVersion + 1);
        }
        int updated = runMapper.update(null, cas);
        if (updated != 1) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "该工作流运行实例正在恢复执行或状态已变更，请刷新后重试");
        }
        run.setStatus(STATUS_RUNNING);
        if (currentVersion != null) {
            run.setVersion(currentVersion + 1);
        }
    }

    private void markRunFailedSafely(AiWorkflowRunEntity run,
                                     Long workflowId,
                                     Long tenantId,
                                     int stepIndex,
                                     AgentGraphNode currentNode,
                                     Map<String, Object> state,
                                     RuntimeException ex) {
        try {
            String errMsg = ex.getMessage() == null || ex.getMessage().isBlank()
                    ? ex.getClass().getSimpleName() : ex.getMessage();
            String summary = errMsg.length() > 1000 ? errMsg.substring(0, 1000) : errMsg;
            persistCheckpoint(
                    tenantId,
                    run.getRunId(),
                    workflowId,
                    stepIndex,
                    currentNode,
                    run.getCurrentNodeId() == null ? "" : run.getCurrentNodeId(),
                    STATUS_FAILED,
                    state,
                    summary
            );
            run.setStatus(STATUS_FAILED);
            run.setOutputSummary(summary);
            run.setFinalStateJson(serializeJson(state));
            run.setCompletedAt(LocalDateTime.now());
            runMapper.updateById(run);
        } catch (Exception ignored) {
            // 保留原始业务异常向外抛出
        }
    }

    private void assertCanViewRun(AuthSubject subject, AiWorkflowRunEntity run) {
        if (subject == null || hasWorkflowWritePrivilege(subject)) {
            return;
        }
        boolean isInitiator = subject.userId() != null
                && run.getTriggeredByUserId() != null
                && subject.userId().equals(run.getTriggeredByUserId());
        if (isInitiator) {
            return;
        }
        Map<String, Object> state = parseStateMap(run.getFinalStateJson());
        AgentGraphNode currentNode = null;
        if (run.getWorkflowId() != null && run.getCurrentNodeId() != null && !run.getCurrentNodeId().isBlank()) {
            AiWorkflowDefEntity def = defMapper.selectById(run.getWorkflowId());
            if (def != null) {
                currentNode = indexNodes(parseNodes(def.getNodesJson())).get(run.getCurrentNodeId());
            }
        }
        if (isAssignedApprover(subject, state, currentNode)) {
            return;
        }
        throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                "无权查看他人发起的 Agent 工作流运行详情或 Checkpoint 快照");
    }

    private void assertCanResumeRun(AuthSubject subject,
                                    AiWorkflowRunEntity run,
                                    Map<String, Object> state,
                                    AgentGraphNode pausedNode) {
        if (hasWorkflowWritePrivilege(subject)) {
            return;
        }
        // HUMAN_APPROVAL 节点严禁发起人自批绕过审批闸门（即便发起人恰好属于审批角色或审批人池也必须拦截）
        boolean isHumanApproval = pausedNode != null && "HUMAN_APPROVAL".equalsIgnoreCase(pausedNode.nodeType());
        boolean isInitiator = subject != null && subject.userId() != null
                && run.getTriggeredByUserId() != null
                && subject.userId().equals(run.getTriggeredByUserId());
        if (isHumanApproval && isInitiator) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "人工审批节点禁止发起人自批（需 ai:workflow:write 权限或由独立审批人/审批角色复核）");
        }
        if (isAssignedApprover(subject, state, pausedNode)) {
            return;
        }
        if (!isHumanApproval && isInitiator) {
            return;
        }
        throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                isHumanApproval
                        ? "人工审批节点禁止发起人自批（需 ai:workflow:write 权限或指定审批人/审批角色）"
                        : "当前用户无权恢复或审批该工作流运行实例（需 ai:workflow:write 权限、运行发起人或指定审批人）");
    }

    private boolean isAssignedApprover(AuthSubject subject,
                                       Map<String, Object> state,
                                       AgentGraphNode pausedNode) {
        if (subject == null) {
            return false;
        }
        if (pausedNode != null && pausedNode.config() != null) {
            if (matchesApproverEntry(subject, pausedNode.config().get("approverUserIds"))
                    || matchesApproverEntry(subject, pausedNode.config().get("approvers"))
                    || matchesApproverEntry(subject, pausedNode.config().get("assigneeId"))
                    || matchesApproverRole(subject, pausedNode.config().get("approverRole"))
                    || matchesApproverRole(subject, pausedNode.config().get("approverRoles"))) {
                return true;
            }
        }
        return state != null && (matchesApproverEntry(subject, state.get("assignedApproverIds"))
                || matchesApproverEntry(subject, state.get("approverUserIds")));
    }

    private boolean matchesApproverRole(AuthSubject subject, Object rawRoles) {
        if (rawRoles == null || subject.roles() == null || subject.roles().isEmpty()) {
            return false;
        }
        Set<String> userRoles = new HashSet<>();
        for (String role : subject.roles()) {
            if (role != null && !role.isBlank()) {
                userRoles.add(role.trim().toUpperCase(Locale.ROOT));
            }
        }
        if (rawRoles instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (item == null) {
                    continue;
                }
                String requiredRole = String.valueOf(item).trim().toUpperCase(Locale.ROOT);
                if (requiredRole.isEmpty()) {
                    continue;
                }
                if ("SUPER_ADMIN".equals(requiredRole)) {
                    if (isPlatformSuperAdmin(subject)) {
                        return true;
                    }
                    continue;
                }
                if (userRoles.contains(requiredRole)) {
                    return true;
                }
            }
            return false;
        }
        String single = String.valueOf(rawRoles).trim().toUpperCase(Locale.ROOT);
        if ("SUPER_ADMIN".equals(single)) {
            return isPlatformSuperAdmin(subject);
        }
        return !single.isEmpty() && userRoles.contains(single);
    }

    /**
     * 解析工作流断点恢复后执行下游节点所应使用的主体上下文：始终还原为原发起人主体，阻断混淆代理人提权。
     */
    private AuthSubject resolveExecutionSubjectForResume(AuthSubject approverSubject,
                                                         AiWorkflowRunEntity run,
                                                         Long tenantId) {
        Long initiatorId = run.getTriggeredByUserId();
        if (initiatorId == null || initiatorId <= 0L) {
            return approverSubject;
        }
        if (approverSubject != null && Objects.equals(approverSubject.userId(), initiatorId)) {
            return approverSubject;
        }
        if (identityDirectorySeam != null) {
            Optional<AuthSubject> loaded = TenantContext.executeAsTenant(tenantId,
                    () -> identityDirectorySeam.loadSubjectByUserId(initiatorId));
            if (loaded.isEmpty()) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "原工作流发起人账号已停用或不存在，拒绝以审批人身份代为执行后续节点");
            }
            AuthSubject initiator = loaded.get();
            if (tenantId != null && initiator.tenantId() != null && !Objects.equals(tenantId, initiator.tenantId())) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "原工作流发起人与实例所属租户不一致，拒绝恢复执行");
            }
            return initiator;
        }
        // 离线单测未注入 IdentityDirectorySeam 时，Fail-Closed 构造最小权限发起人主体，严禁借审批人特权执行
        String fallbackUsername = run.getTriggeredByUsername() == null
                ? "user-" + initiatorId : run.getTriggeredByUsername();
        return new AuthSubject(
                initiatorId,
                fallbackUsername,
                fallbackUsername,
                tenantId == null ? 0L : tenantId,
                null,
                Set.of(),
                List.of(),
                List.of("ai:workflow:read"),
                DataScopeLevel.SELF_ONLY,
                "WORKFLOW_RESUME"
        );
    }

    private boolean matchesApproverEntry(AuthSubject subject, Object raw) {
        if (raw == null) {
            return false;
        }
        String userIdStr = subject.userId() == null ? "" : String.valueOf(subject.userId());
        String username = subject.username() == null ? "" : subject.username().trim();
        if (raw instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (item != null && (String.valueOf(item).trim().equals(userIdStr)
                        || (!username.isEmpty() && String.valueOf(item).trim().equalsIgnoreCase(username)))) {
                    return true;
                }
            }
            return false;
        }
        String text = String.valueOf(raw).trim();
        return (!userIdStr.isEmpty() && text.equals(userIdStr))
                || (!username.isEmpty() && text.equalsIgnoreCase(username));
    }

    private boolean hasWorkflowWritePrivilege(AuthSubject subject) {
        if (isPlatformSuperAdmin(subject)) {
            return true;
        }
        return subject != null && subject.permissions() != null
                && (subject.permissions().contains("ai:workflow:write")
                || subject.permissions().contains("*"));
    }

    private boolean isPlatformSuperAdmin(AuthSubject subject) {
        return subject != null
                && Long.valueOf(0L).equals(subject.tenantId())
                && subject.roles() != null
                && subject.roles().contains("SUPER_ADMIN");
    }

    private void applySanitizedInitialContext(AuthSubject subject,
                                              Map<String, Object> initialContext,
                                              Map<String, Object> target) {
        for (Map.Entry<String, Object> entry : initialContext.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                continue;
            }
            String trimmedKey = key.trim();
            if (isProtectedStateKey(trimmedKey)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止在 initialContext 中覆盖受保护工作流状态键: " + trimmedKey);
            }
            target.put(trimmedKey, sanitizeStateValue(subject, entry.getValue()));
        }
    }

    private void applyAllowlistedStatePatch(AuthSubject subject,
                                            Map<String, Object> statePatch,
                                            Map<String, Object> target) {
        for (Map.Entry<String, Object> entry : statePatch.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                continue;
            }
            String trimmedKey = key.trim();
            if (isProtectedStateKey(trimmedKey) || !ALLOWED_STATE_PATCH_KEYS.contains(trimmedKey)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "statePatch 包含受限或未在白名单内的状态键: " + trimmedKey);
            }
            target.put(trimmedKey, sanitizeStateValue(subject, entry.getValue()));
        }
    }

    private boolean isProtectedStateKey(String key) {
        return PROTECTED_STATE_KEYS.contains(key)
                || key.startsWith("__bf_")
                || key.startsWith("mcp_");
    }

    private Object sanitizeStateValue(AuthSubject subject, Object value) {
        if (value instanceof String text) {
            return guardAndRedactUserText(subject, text);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> cleanMap = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                cleanMap.put(String.valueOf(entry.getKey()), sanitizeStateValue(subject, entry.getValue()));
            }
            return cleanMap;
        }
        if (value instanceof List<?> list) {
            List<Object> cleanList = new ArrayList<>(list.size());
            for (Object item : list) {
                cleanList.add(sanitizeStateValue(subject, item));
            }
            return cleanList;
        }
        return value;
    }

    private String guardAndRedactUserText(AuthSubject subject, String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        AiGuardContext ctx = new AiGuardContext();
        ctx.setTenantId(resolveTenantId(subject));
        ctx.setDepartmentId(subject == null || subject.departmentId() == null ? 0L : subject.departmentId());
        ctx.setUserId(subject == null || subject.userId() == null ? 0L : subject.userId());
        ctx.setUsername(subject == null ? "system" : subject.username());
        ctx.setOriginalPrompt(text);
        ctx.setSanitizedPrompt(text);
        promptInjectionGuard.preExecute(ctx);
        piiRedactionGuard.preExecute(ctx);
        return ctx.getSanitizedPrompt();
    }

    private Long resolveTenantId(AuthSubject subject) {
        Long explicit = TenantContext.getExplicitTenantId();
        if (explicit != null) {
            return explicit;
        }
        return subject == null || subject.tenantId() == null ? 0L : subject.tenantId();
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private WorkflowDefView toDefView(AiWorkflowDefEntity entity) {
        return new WorkflowDefView(
                entity.getId(),
                entity.getWorkflowCode(),
                entity.getWorkflowName(),
                entity.getDescription(),
                parseNodes(entity.getNodesJson()),
                entity.getNodesJson(),
                normalizeMaxSteps(entity.getMaxSteps()),
                entity.getDefaultProviderCode(),
                entity.getStatus(),
                graphEngine.engineName(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private WorkflowRunView toRunView(AiWorkflowRunEntity run, List<AiWorkflowCheckpointEntity> checkpoints) {
        int steps = run.getStepsExecuted() == null ? 0 : run.getStepsExecuted();
        return new WorkflowRunView(
                run.getId(),
                run.getRunId(),
                run.getWorkflowId(),
                run.getWorkflowCode(),
                run.getWorkflowName(),
                run.getEngineName(),
                run.getStatus(),
                run.getCurrentNodeId(),
                steps,
                steps,
                run.getInputPrompt(),
                run.getOutputSummary(),
                parseStateMap(run.getFinalStateJson()),
                run.getFinalStateJson(),
                run.getProviderCode(),
                run.getModelName(),
                run.getTriggeredByUsername(),
                run.getStartedAt(),
                run.getCompletedAt(),
                checkpoints.stream().map(this::toCheckpointView).toList()
        );
    }

    private WorkflowCheckpointView toCheckpointView(AiWorkflowCheckpointEntity cp) {
        int seq = cp.getStepIndex() == null ? 0 : cp.getStepIndex();
        return new WorkflowCheckpointView(
                cp.getId(),
                cp.getRunId(),
                cp.getWorkflowId(),
                seq,
                seq,
                cp.getNodeId(),
                cp.getNodeName(),
                cp.getNodeType(),
                cp.getCheckpointStatus(),
                parseStateMap(cp.getStateJson()),
                cp.getStateJson(),
                cp.getRunId() + ":" + seq,
                cp.getNote(),
                cp.getCreatedAt()
        );
    }

    public record SaveWorkflowCommand(
            String workflowCode,
            String workflowName,
            String description,
            List<AgentGraphNode> nodes,
            String nodesJson,
            Integer maxSteps,
            String defaultProviderCode,
            String status
    ) {
    }

    public record StartWorkflowRunCommand(
            String inputPrompt,
            String providerCode,
            String modelName,
            Boolean autoApprove,
            String interruptAtNode,
            Map<String, Object> initialContext
    ) {
    }

    public record ResumeWorkflowRunCommand(
            Boolean approved,
            String approvalComment,
            String additionalInput,
            Map<String, Object> statePatch
    ) {
    }

    public record WorkflowDefView(
            Long id,
            String workflowCode,
            String workflowName,
            String description,
            List<AgentGraphNode> nodes,
            String nodesJson,
            int maxSteps,
            String defaultProviderCode,
            String status,
            String engineName,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record WorkflowRunView(
            Long id,
            String runId,
            Long workflowId,
            String workflowCode,
            String workflowName,
            String engineName,
            String status,
            String currentNodeId,
            int stepsExecuted,
            int stepCount,
            String inputPrompt,
            String outputSummary,
            Map<String, Object> state,
            String stateJson,
            String providerCode,
            String modelName,
            String triggeredByUsername,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            List<WorkflowCheckpointView> checkpoints
    ) {
    }

    public record WorkflowCheckpointView(
            Long id,
            String runId,
            Long workflowId,
            int stepIndex,
            int checkpointSeq,
            String nodeId,
            String nodeName,
            String nodeType,
            String checkpointStatus,
            Map<String, Object> state,
            String stateSnapshotJson,
            String resumeToken,
            String note,
            LocalDateTime createdAt
    ) {
    }
}
