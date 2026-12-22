package com.bootfather.module.workflow;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.bootfather.core.ai.agent.service.AgentWorkflowService;
import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import java.time.Duration;
import com.bootfather.module.workflow.adapter.WorkflowHighRiskToolApprovalAdapter;
import com.bootfather.module.workflow.domain.WfInstanceEntity;
import com.bootfather.module.workflow.domain.WfProcessDefEntity;
import com.bootfather.module.workflow.domain.WfTaskEntity;
import com.bootfather.module.workflow.event.WorkflowApprovalCompletedEvent;
import com.bootfather.module.workflow.mapper.WfInstanceMapper;
import com.bootfather.module.workflow.mapper.WfProcessDefMapper;
import com.bootfather.module.workflow.mapper.WfTaskMapper;
import com.bootfather.module.workflow.model.SaveProcessDefCommand;
import com.bootfather.module.workflow.model.StartApprovalCommand;
import com.bootfather.module.workflow.model.WfInstanceView;
import com.bootfather.module.workflow.model.WfProcessDefView;
import com.bootfather.module.workflow.model.WfTaskView;
import com.bootfather.module.workflow.service.ApprovalWorkflowService;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 轻量级审批流引擎核心状态机与高危 AI 工具 HITL 审批适配器单元测试。
 *
 * <p>覆盖或签（{@code OR_SIGN}）、会签（{@code AND_SIGN}）、转办（{@code transfer}）、
 * 驳回（{@code reject}）、退回（{@code return}）以及 {@link WorkflowHighRiskToolApprovalAdapter} 桥接逻辑。</p>
 */
class ApprovalWorkflowLogicTest {

    private WfProcessDefMapper processDefMapper;
    private WfInstanceMapper instanceMapper;
    private WfTaskMapper taskMapper;
    private ApprovalWorkflowService workflowService;
    private WorkflowHighRiskToolApprovalAdapter hitlAdapter;

    private Map<String, WfProcessDefEntity> processDefsByCode;
    private Map<Long, WfInstanceEntity> instancesById;
    private Map<Long, WfTaskEntity> tasksById;
    private AtomicLong idSeq;
    private String activeLookupProcessCode;

    private AuthSubject opsSubject;
    private AuthSubject superAdminSubject;
    private AuthSubject delegateSubject;
    private AuthSubject outsiderSubject;
    private List<Object> publishedEvents;
    private IdentityDirectorySeam identityDirectory;

    @BeforeAll
    static void initMyBatisLambdaCache() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, WfProcessDefEntity.class);
        TableInfoHelper.initTableInfo(assistant, WfInstanceEntity.class);
        TableInfoHelper.initTableInfo(assistant, WfTaskEntity.class);
    }

    @BeforeEach
    void setUp() {
        processDefMapper = mock(WfProcessDefMapper.class);
        instanceMapper = mock(WfInstanceMapper.class);
        taskMapper = mock(WfTaskMapper.class);

        processDefsByCode = new LinkedHashMap<>();
        instancesById = new LinkedHashMap<>();
        tasksById = new LinkedHashMap<>();
        idSeq = new AtomicLong(1000L);

        when(processDefMapper.selectOne(any())).thenAnswer(inv -> processDefsByCode.get(activeLookupProcessCode));
        when(processDefMapper.selectCount(any())).thenReturn(0L);
        when(processDefMapper.insert(any(WfProcessDefEntity.class))).thenAnswer(inv -> {
            WfProcessDefEntity entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(idSeq.incrementAndGet());
            }
            processDefsByCode.put(entity.getProcessCode(), entity);
            return 1;
        });

        when(instanceMapper.insert(any(WfInstanceEntity.class))).thenAnswer(inv -> {
            WfInstanceEntity entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(idSeq.incrementAndGet());
            }
            instancesById.put(entity.getId(), entity);
            return 1;
        });
        when(instanceMapper.selectById(any(Long.class))).thenAnswer(inv -> instancesById.get(inv.getArgument(0)));
        when(instanceMapper.updateById(any(WfInstanceEntity.class))).thenAnswer(inv -> {
            WfInstanceEntity entity = inv.getArgument(0);
            instancesById.put(entity.getId(), entity);
            return 1;
        });

        when(taskMapper.insert(any(WfTaskEntity.class))).thenAnswer(inv -> {
            WfTaskEntity entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(idSeq.incrementAndGet());
            }
            tasksById.put(entity.getId(), entity);
            return 1;
        });
        when(taskMapper.selectById(any(Long.class))).thenAnswer(inv -> tasksById.get(inv.getArgument(0)));
        when(taskMapper.updateById(any(WfTaskEntity.class))).thenAnswer(inv -> {
            WfTaskEntity entity = inv.getArgument(0);
            tasksById.put(entity.getId(), entity);
            return 1;
        });
        when(taskMapper.selectList(any())).thenAnswer(inv -> {
            List<WfTaskEntity> list = new ArrayList<>(tasksById.values());
            list.sort(Comparator.comparing(WfTaskEntity::getId));
            return list;
        });

        ObjectMapper objectMapper = new ObjectMapper();
        publishedEvents = new ArrayList<>();
        ApplicationEventPublisher eventPublisher = publishedEvents::add;
        identityDirectory = mock(IdentityDirectorySeam.class);
        when(identityDirectory.findUserById(400L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(400L, "admin", "", "真实超管姓名", 0L, 100L, true)));
        when(identityDirectory.findUserById(401L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(401L, "eng_lead", "", "真实研发总监", 0L, 101L, true)));
        when(identityDirectory.findUserById(402L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(402L, "fin_staff", "", "真实财务专员", 0L, 102L, true)));
        when(identityDirectory.findUserByUsername(eq("admin"), any())).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(400L, "admin", "", "真实超管姓名", 0L, 100L, true)));
        when(identityDirectory.findUserByUsername(eq("eng_lead"), any())).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(401L, "eng_lead", "", "真实研发总监", 0L, 101L, true)));
        when(identityDirectory.findUserByUsername(eq("fin_staff"), any())).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(402L, "fin_staff", "", "真实财务专员", 0L, 102L, true)));
        @SuppressWarnings("unchecked")
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(identityDirectory.findUserById(702L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(702L, "tenant_ops", "", "租户运维", 1001L, 201L, true)));
        when(dirProvider.getIfAvailable()).thenReturn(identityDirectory);

        workflowService = new ApprovalWorkflowService(
                processDefMapper, instanceMapper, taskMapper, objectMapper, dirProvider, eventPublisher);
        hitlAdapter = new WorkflowHighRiskToolApprovalAdapter(workflowService, objectMapper, dirProvider);

        opsSubject = new AuthSubject(
                401L,
                "eng_lead",
                "研发工程主管",
                0L,
                101L,
                Set.of(101L),
                List.of("DEPT_MANAGER"),
                List.of("plugin:workflow:read", "iam:role:write"),
                DataScopeLevel.DEPT_AND_CHILDREN,
                "WEB"
        );
        superAdminSubject = new AuthSubject(
                400L,
                "admin",
                "平台超级管理员",
                0L,
                100L,
                Set.of(100L, 101L, 102L),
                List.of("SUPER_ADMIN"),
                List.of("*"),
                DataScopeLevel.ALL,
                "WEB"
        );
        delegateSubject = new AuthSubject(
                402L,
                "fin_staff",
                "财务合规专员",
                0L,
                102L,
                Set.of(102L),
                List.of("STAFF_MEMBER"),
                List.of("plugin:workflow:read"),
                DataScopeLevel.SELF_ONLY,
                "WEB"
        );
        outsiderSubject = new AuthSubject(
                999L,
                "outsider",
                "无关员工",
                0L,
                102L,
                Set.of(102L),
                List.of("STAFF_MEMBER"),
                List.of("plugin:workflow:read"),
                DataScopeLevel.SELF_ONLY,
                "WEB"
        );
    }

    @Test
    @DisplayName("OR_SIGN: first approval completes instance and auto-closes sibling pending tasks")
    void shouldCompleteOrSignOnFirstApprovalAndAutoCloseSiblings() {
        registerDef("leave-or-sign", "请假或签审批", ApprovalWorkflowService.MODE_OR_SIGN, "[400, 401]");
        activeLookupProcessCode = "leave-or-sign";

        WfInstanceView started = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "leave-or-sign", "年假申请 3 天", "LEAVE", "{\"days\":3}", List.of()));
        assertThat(started.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(started.tasks()).hasSize(2);

        Long firstTaskId = started.tasks().get(0).id();
        Long secondTaskId = started.tasks().get(1).id();

        WfInstanceView approved = workflowService.approveTask(superAdminSubject, firstTaskId, "准假");

        assertThat(approved.status()).isEqualTo(ApprovalWorkflowService.STATUS_APPROVED);
        assertThat(approved.completedAt()).isNotNull();
        assertThat(started.tasks().get(0).assigneeName()).isEqualTo("真实超管姓名");
        assertThat(started.tasks().get(1).assigneeName()).isEqualTo("真实研发总监");
        assertThat(tasksById.get(firstTaskId).getDecision()).isEqualTo(ApprovalWorkflowService.DECISION_APPROVED);
        assertThat(tasksById.get(secondTaskId).getDecision()).isEqualTo(ApprovalWorkflowService.DECISION_AUTO_CLOSED);
        assertThat(publishedEvents).hasSize(1);
        assertThat(((WorkflowApprovalCompletedEvent) publishedEvents.get(0)).getStatus()).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("AND_SIGN: requires all approvers before completing instance")
    void shouldRequireAllApproversForAndSign() {
        registerDef("budget-and-sign", "大额预算会签", ApprovalWorkflowService.MODE_AND_SIGN, "[400, 401]");
        activeLookupProcessCode = "budget-and-sign";

        WfInstanceView started = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "budget-and-sign", "采购 GPU 算力节点", "EXPENSE", "{\"amount\":280000}", List.of()));
        assertThat(started.tasks()).hasSize(2);

        Long task1 = started.tasks().get(0).id();
        Long task2 = started.tasks().get(1).id();

        WfInstanceView afterFirst = workflowService.approveTask(superAdminSubject, task1, "技术评审通过");
        assertThat(afterFirst.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(afterFirst.completedAt()).isNull();

        WfInstanceView afterSecond = workflowService.approveTask(opsSubject, task2, "财务复核通过");
        assertThat(afterSecond.status()).isEqualTo(ApprovalWorkflowService.STATUS_APPROVED);
        assertThat(afterSecond.completedAt()).isNotNull();
    }

    @Test
    @DisplayName("Transfer in AND_SIGN: marks original TRANSFERRED, spawns new PENDING task, and waits for delegate")
    void shouldHandleTransferAndCountersignCorrectly() {
        registerDef("release-and-sign", "生产发版会签", ApprovalWorkflowService.MODE_AND_SIGN, "[400, 401]");
        activeLookupProcessCode = "release-and-sign";

        WfInstanceView started = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "release-and-sign", "核心支付网关 v2.0 发版", "RELEASE", "{}", List.of()));
        Long adminTaskId = started.tasks().get(0).id();
        Long leadTaskId = started.tasks().get(1).id();

        WfInstanceView afterTransfer = workflowService.transferTask(
                opsSubject, leadTaskId, 402L, "财务合规专员", "出差中，转交合规同事");
        assertThat(afterTransfer.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(tasksById.get(leadTaskId).getDecision()).isEqualTo(ApprovalWorkflowService.DECISION_TRANSFERRED);

        WfTaskView delegatedTask = afterTransfer.tasks().stream()
                .filter(t -> Long.valueOf(402L).equals(t.assigneeId()))
                .findFirst()
                .orElseThrow();
        assertThat(delegatedTask.decision()).isEqualTo(ApprovalWorkflowService.DECISION_PENDING);

        // First approver approves -> still PENDING because delegated task (402) is pending
        WfInstanceView afterAdmin = workflowService.approveTask(superAdminSubject, adminTaskId, "运维通过");
        assertThat(afterAdmin.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);

        // Delegated approver approves -> all non-transferred tasks approved -> APPROVED
        WfInstanceView completed = workflowService.approveTask(delegateSubject, delegatedTask.id(), "合规通过");
        assertThat(completed.status()).isEqualTo(ApprovalWorkflowService.STATUS_APPROVED);
        assertThat(completed.completedAt()).isNotNull();
    }

    @Test
    @DisplayName("Return task marks task and instance RETURNED and auto-closes sibling tasks")
    void shouldReturnTaskToApplicant() {
        registerDef("contract-review", "合同法务审批", ApprovalWorkflowService.MODE_AND_SIGN, "[400, 401]");
        activeLookupProcessCode = "contract-review";

        WfInstanceView started = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "contract-review", "年度云服务合同", "CONTRACT", "{}", List.of()));
        Long task1 = started.tasks().get(0).id();
        Long task2 = started.tasks().get(1).id();

        WfInstanceView returned = workflowService.returnTask(superAdminSubject, task1, "请补充供应商资质附件");

        assertThat(returned.status()).isEqualTo(ApprovalWorkflowService.STATUS_RETURNED);
        assertThat(returned.completedAt()).isNotNull();
        assertThat(tasksById.get(task1).getDecision()).isEqualTo(ApprovalWorkflowService.DECISION_RETURNED);
        assertThat(tasksById.get(task2).getDecision()).isEqualTo(ApprovalWorkflowService.DECISION_AUTO_CLOSED);
    }

    @Test
    @DisplayName("Strict assignee authorization rejects unrelated user with AUTH_FORBIDDEN; applicant can withdraw PENDING")
    void shouldEnforceAssigneeAuthAndAllowApplicantWithdraw() {
        registerDef("expense-auth", "费用审批", ApprovalWorkflowService.MODE_OR_SIGN, "[400, 401]");
        activeLookupProcessCode = "expense-auth";

        WfInstanceView started = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "expense-auth", "差旅报销", "EXPENSE", "{}", List.of()));
        Long taskForAdmin = started.tasks().get(0).id();

        assertThatThrownBy(() -> workflowService.approveTask(outsiderSubject, taskForAdmin, "越权审批"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        assertThatThrownBy(() -> workflowService.rejectTask(outsiderSubject, taskForAdmin, "越权驳回"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        assertThatThrownBy(() -> workflowService.withdrawInstance(outsiderSubject, started.id(), "越权撤回"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));

        WfInstanceView withdrawn = workflowService.withdrawInstance(opsSubject, started.id(), "金额填写有误撤回");
        assertThat(withdrawn.status()).isEqualTo(ApprovalWorkflowService.STATUS_WITHDRAWN);
        assertThat(tasksById.get(taskForAdmin).getDecision()).isEqualTo(ApprovalWorkflowService.DECISION_AUTO_CLOSED);
    }

    @Test
    @DisplayName("WorkflowHighRiskToolApprovalAdapter bridges high-risk MCP tools to bf_wf_instance")
    void shouldBridgeHighRiskMcpToolToWorkflowInstance() {
        registerDef(ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE,
                "高危 AI 工具调用审批", ApprovalWorkflowService.MODE_OR_SIGN, "[400]");
        activeLookupProcessCode = ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE;

        McpToolDescriptor highRiskTool = new McpToolDescriptor(
                "platform.system.reset_cache",
                "清理平台高危缓存命名空间",
                "iam:role:write",
                "HIGH",
                true,
                "LOCAL",
                Map.of("type", "object")
        );
        McpToolDescriptor lowRiskTool = new McpToolDescriptor(
                "platform.health.summary",
                "健康摘要",
                "ai:mcp:use",
                "LOW",
                false,
                "LOCAL",
                Map.of()
        );

        assertThat(hitlAdapter.requiresExternalApproval(lowRiskTool, opsSubject, Map.of())).isFalse();
        assertThat(hitlAdapter.requiresExternalApproval(highRiskTool, superAdminSubject, Map.of())).isFalse();
        assertThat(hitlAdapter.requiresExternalApproval(highRiskTool, opsSubject, Map.of("namespace", "auth")))
                .isTrue();

        String instanceNo = hitlAdapter.submitApprovalTicket(
                highRiskTool, opsSubject, Map.of("namespace", "auth"));

        assertThat(instanceNo).startsWith("WF-");
        assertThat(instancesById).hasSize(1);
        WfInstanceEntity created = instancesById.values().iterator().next();
        assertThat(created.getInstanceNo()).isEqualTo(instanceNo);
        assertThat(created.getBusinessType()).isEqualTo(ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE);
        assertThat(created.getStatus()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(created.getBusinessPayloadJson())
                .contains("platform.system.reset_cache")
                .contains("auth");
        assertThat(tasksById).hasSize(1);
        assertThat(tasksById.values().iterator().next().getAssigneeId()).isEqualTo(400L);
    }

    @Test
    @DisplayName("Multi-step workflow advances sequentially from Step 1 to Step 2 and completes only on final step")
    void shouldAdvanceSequentiallyAcrossTwoStepsWithFrontendNodesJson() {
        String frontendNodesJson = """
                [
                  {"nodeName":"部门主管初审","assignees":["eng_lead"],"approvalMode":"OR_SIGN"},
                  {"nodeName":"超管与财务终审会签","assignees":["admin","402"],"approvalMode":"AND_SIGN"}
                ]
                """;
        WfProcessDefView createdDef = workflowService.createDefinition(new SaveProcessDefCommand(
                "multi-step-capex",
                "多级资本采购审批",
                null,
                null,
                null,
                frontendNodesJson,
                "两级顺序审批测试",
                "ACTIVE"
        ));
        assertThat(createdDef.approverUserIds()).containsExactly(401L);
        assertThat(createdDef.nodesJson()).contains("部门主管初审").contains("超管与财务终审会签");

        activeLookupProcessCode = "multi-step-capex";
        WfInstanceView started = workflowService.startInstance(delegateSubject, new StartApprovalCommand(
                "multi-step-capex", "采购 AI 集群服务器", "CAPEX", "{\"budget\":500000}", List.of()));
        assertThat(started.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(started.currentStep()).isEqualTo(1);
        assertThat(started.tasks()).hasSize(1);
        assertThat(started.tasks().get(0).stepOrder()).isEqualTo(1);
        assertThat(started.tasks().get(0).stepName()).isEqualTo("部门主管初审");
        assertThat(started.tasks().get(0).assigneeId()).isEqualTo(401L);

        // Step 1 approve -> advances to Step 2 and spawns 2 AND_SIGN tasks, instance stays PENDING
        WfInstanceView afterStep1 = workflowService.approveTask(opsSubject, started.tasks().get(0).id(), "初审同意");
        assertThat(afterStep1.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(afterStep1.currentStep()).isEqualTo(2);
        assertThat(afterStep1.completedAt()).isNull();
        assertThat(publishedEvents).isEmpty();

        List<WfTaskView> step2Tasks = afterStep1.tasks().stream()
                .filter(t -> t.stepOrder() == 2)
                .toList();
        assertThat(step2Tasks).hasSize(2);
        assertThat(step2Tasks).allSatisfy(t -> {
            assertThat(t.stepName()).isEqualTo("超管与财务终审会签");
            assertThat(t.decision()).isEqualTo(ApprovalWorkflowService.DECISION_PENDING);
        });
        WfTaskView adminStep2Task = step2Tasks.stream().filter(t -> Long.valueOf(400L).equals(t.assigneeId()))
                .findFirst().orElseThrow();
        WfTaskView finStep2Task = step2Tasks.stream().filter(t -> Long.valueOf(402L).equals(t.assigneeId()))
                .findFirst().orElseThrow();

        // Step 2 first AND_SIGN approval -> still PENDING at step 2
        WfInstanceView afterStep2First = workflowService.approveTask(superAdminSubject, adminStep2Task.id(), "超管同意");
        assertThat(afterStep2First.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(afterStep2First.currentStep()).isEqualTo(2);
        assertThat(publishedEvents).isEmpty();

        // Step 2 final approval -> APPROVED + completion event published
        WfInstanceView afterStep2Final = workflowService.approveTask(delegateSubject, finStep2Task.id(), "财务终审通过");
        assertThat(afterStep2Final.status()).isEqualTo(ApprovalWorkflowService.STATUS_APPROVED);
        assertThat(afterStep2Final.completedAt()).isNotNull();
        assertThat(publishedEvents).hasSize(1);
    }

    @Test
    @DisplayName("FormWorkflowTriggerSeam starts LOWCODE_FORM instance and HITL completion resumes AgentWorkflowService")
    void formTriggerSeamAndHitlAgentResumeWork() {
        registerDef("form-approval", "动态表单审批", ApprovalWorkflowService.MODE_OR_SIGN, "[400]");
        activeLookupProcessCode = "form-approval";

        Optional<String> wfNo = workflowService.startFormApproval(
                401L, "研发总监", "form-approval", "资产领用申请 - 研发总监", "{\"asset\":\"MacBook\"}");
        assertThat(wfNo).isPresent();
        assertThat(wfNo.get()).startsWith("WF-");
        WfInstanceEntity formInst = instancesById.values().iterator().next();
        assertThat(formInst.getBusinessType()).isEqualTo(ApprovalWorkflowService.LOWCODE_FORM_BUSINESS_TYPE);

        AgentWorkflowService agentWorkflowService = mock(AgentWorkflowService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AgentWorkflowService> agentProvider = mock(ObjectProvider.class);
        when(agentProvider.getIfAvailable()).thenReturn(agentWorkflowService);
        @SuppressWarnings("unchecked")
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(identityDirectory.findUserById(702L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(702L, "tenant_ops", "", "租户运维", 1001L, 201L, true)));
        when(dirProvider.getIfAvailable()).thenReturn(identityDirectory);

        WorkflowHighRiskToolApprovalAdapter adapterWithAgent = new WorkflowHighRiskToolApprovalAdapter(
                workflowService, new ObjectMapper(), dirProvider, agentProvider);
        WorkflowApprovalCompletedEvent approvedEvent = new WorkflowApprovalCompletedEvent(
                this,
                99L,
                "WF-20261205-HITL01",
                ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE,
                401L,
                ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                ApprovalWorkflowService.STATUS_APPROVED,
                "{\"toolName\":\"platform.system.reset_cache\",\"workflowRunId\":\"run-hitl-999\"}",
                LocalDateTime.now()
        );
        adapterWithAgent.onWorkflowApprovalCompleted(approvedEvent);

        verify(agentWorkflowService).resumeRunAfterExternalApproval(any(), eq("run-hitl-999"), any());
        ArgumentCaptor<IdentityDirectorySeam.OperationAuditEvent> auditCaptor =
                ArgumentCaptor.forClass(IdentityDirectorySeam.OperationAuditEvent.class);
        verify(identityDirectory).recordOperationAudit(auditCaptor.capture());
        assertThat(auditCaptor.getValue().action()).isEqualTo("MCP_HITL_APPROVED");
    }

    @Test
    @DisplayName("Tenant-scoped SUPER_ADMIN cannot bypass HITL; direct approval issues single-use cache grant")
    void tenantSuperAdminBlockedAndDirectMcpApprovalGrantsSingleUseRetry() {
        AuthSubject tenantSuperAdmin = new AuthSubject(
                701L, "tenant_admin", "租户超管", 1001L, 200L, Set.of(200L),
                List.of("SUPER_ADMIN"), List.of("*"), DataScopeLevel.ALL, "WEB");
        AuthSubject tenantApplicant = new AuthSubject(
                702L, "tenant_ops", "租户运维", 1001L, 201L, Set.of(201L),
                List.of("STAFF_MEMBER"), List.of("infra:param:write"), DataScopeLevel.SELF_ONLY, "WEB");

        McpToolDescriptor highRiskTool = new McpToolDescriptor(
                "platform.system.reset_cache", "重置缓存", "infra:param:write",
                "HIGH", true, "LOCAL", Map.of());

        MultiLevelCacheService cacheService = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-test", 100, Duration.ofMinutes(15));
        @SuppressWarnings("unchecked")
        ObjectProvider<MultiLevelCacheService> cacheProvider = mock(ObjectProvider.class);
        when(cacheProvider.getIfAvailable()).thenReturn(cacheService);
        @SuppressWarnings("unchecked")
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(identityDirectory.findUserById(702L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(702L, "tenant_ops", "", "租户运维", 1001L, 201L, true)));
        when(dirProvider.getIfAvailable()).thenReturn(identityDirectory);

        WorkflowHighRiskToolApprovalAdapter adapter = new WorkflowHighRiskToolApprovalAdapter(
                workflowService, new ObjectMapper(), dirProvider, null, cacheProvider);

        // Tenant-scoped SUPER_ADMIN (tenantId != 0) MUST still require approval
        assertThat(adapter.requiresExternalApproval(highRiskTool, tenantSuperAdmin, Map.of())).isTrue();
        // Applicant initially requires approval
        assertThat(adapter.requiresExternalApproval(highRiskTool, tenantApplicant, Map.of())).isTrue();

        // Direct MCP approval (no workflowRunId) issues single-use grant in MultiLevelCacheService
        WorkflowApprovalCompletedEvent directApproved = new WorkflowApprovalCompletedEvent(
                this,
                108L,
                "WF-20261206-DIRECT1",
                ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE,
                702L,
                1001L,
                ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                ApprovalWorkflowService.STATUS_APPROVED,
                "{\"toolName\":\"platform.system.reset_cache\",\"applicantTenantId\":1001}",
                LocalDateTime.now()
        );
        adapter.onWorkflowApprovalCompleted(directApproved);

        // First retry consumes single-use grant -> allowed (returns false); second call requires approval again!
        assertThat(adapter.requiresExternalApproval(highRiskTool, tenantApplicant, Map.of())).isFalse();
        assertThat(adapter.requiresExternalApproval(highRiskTool, tenantApplicant, Map.of())).isTrue();
    }

    @Test
    @DisplayName("HITL resume preserves original applicant userId/tenantId; AI_HITL sourceType & category are honored")
    void hitlResumePreservesApplicantContextAndAiHitlSourceTypeHonored() {
        AgentWorkflowService agentWorkflowService = mock(AgentWorkflowService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AgentWorkflowService> agentProvider = mock(ObjectProvider.class);
        when(agentProvider.getIfAvailable()).thenReturn(agentWorkflowService);
        @SuppressWarnings("unchecked")
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(identityDirectory.findUserById(702L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(702L, "tenant_ops", "", "租户运维", 1001L, 201L, true)));
        when(dirProvider.getIfAvailable()).thenReturn(identityDirectory);

        // Align 401L credential tenant with event tenant 2002L for same-tenant HITL resume verification
        when(identityDirectory.findUserById(401L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(401L, "eng_lead", "", "真实研发总监", 2002L, 101L, true)));

        WorkflowHighRiskToolApprovalAdapter adapter = new WorkflowHighRiskToolApprovalAdapter(
                workflowService, new ObjectMapper(), dirProvider, agentProvider, null);

        WorkflowApprovalCompletedEvent approvedEvent = new WorkflowApprovalCompletedEvent(
                this,
                109L,
                "WF-20261206-CTX01",
                ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE,
                401L,
                2002L,
                ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                ApprovalWorkflowService.STATUS_APPROVED,
                "{\"toolName\":\"platform.system.reset_cache\",\"workflowRunId\":\"run-ctx-2002\"}",
                LocalDateTime.now()
        );
        adapter.onWorkflowApprovalCompleted(approvedEvent);

        ArgumentCaptor<AuthSubject> subjectCaptor = ArgumentCaptor.forClass(AuthSubject.class);
        verify(agentWorkflowService).resumeRunAfterExternalApproval(subjectCaptor.capture(), eq("run-ctx-2002"), any());
        assertThat(subjectCaptor.getValue().userId()).isEqualTo(401L);
        assertThat(subjectCaptor.getValue().tenantId()).isEqualTo(2002L);
        assertThat(subjectCaptor.getValue().username()).isEqualTo("eng_lead");

        // Verify category & sourceType="AI_HITL" -> aiHitl=true
        WfProcessDefView defView = workflowService.createDefinition(new SaveProcessDefCommand(
                "ai-risk-review", "AI 高危治理审批", ApprovalWorkflowService.MODE_OR_SIGN,
                List.of(400L), null, null, "AI 治理流程", "ACTIVE", "AI_GOVERNANCE"));
        assertThat(defView.category()).isEqualTo("AI_GOVERNANCE");

        activeLookupProcessCode = "ai-risk-review";
        WfInstanceView hitlView = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "ai-risk-review", "AI HITL 人工确认", "AI_HITL", "{\"toolName\":\"archive_accounts\"}", List.of()));
        assertThat(hitlView.aiHitl()).isTrue();
    }

    @Test
    @DisplayName("v1.2.4 hardening: MCP grant binds arguments, numeric cross-tenant approver rejected, HITL self-approval & self-transfer blocked")
    void v124HardeningBlocksArgSubstitutionCrossTenantNumericApproverAndHitlSelfApproval() {
        // 1. Argument substitution MUST NOT consume a grant approved for different arguments
        McpToolDescriptor highRiskTool = new McpToolDescriptor(
                "platform.system.reset_cache", "重置缓存", "LOCAL", "HIGH", true, "iam:role:write", Map.of());
        AuthSubject applicant = new AuthSubject(
                702L, "tenant_ops", "租户运维", 1001L, 301L, Set.of(301L),
                List.of("TENANT_ADMIN"), List.of("ai:mcp:use"), DataScopeLevel.ALL, "WEB");
        MultiLevelCacheService cache = new MultiLevelCacheService(null, new ObjectMapper(), "bf_test", 100, Duration.ofMinutes(1));
        @SuppressWarnings("unchecked")
        ObjectProvider<MultiLevelCacheService> cacheProvider = mock(ObjectProvider.class);
        when(cacheProvider.getIfAvailable()).thenReturn(cache);
        WorkflowHighRiskToolApprovalAdapter cachedAdapter = new WorkflowHighRiskToolApprovalAdapter(
                workflowService, new ObjectMapper(), null, null, cacheProvider);

        WorkflowApprovalCompletedEvent approved = new WorkflowApprovalCompletedEvent(
                this, 201L, "WF-ARG-BIND", ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE,
                702L, 1001L, ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                ApprovalWorkflowService.STATUS_APPROVED,
                "{\"toolName\":\"platform.system.reset_cache\",\"applicantTenantId\":1001,"
                        + "\"arguments\":{\"namespace\":\"demo\"}}",
                LocalDateTime.now()
        );
        cachedAdapter.onWorkflowApprovalCompleted(approved);

        // Destructive substituted args MUST be rejected (still requires approval)
        assertThat(cachedAdapter.requiresExternalApproval(highRiskTool, applicant, Map.of("namespace", "all"))).isTrue();
        // Exact approved args consume the single-use grant atomically once
        assertThat(cachedAdapter.requiresExternalApproval(highRiskTool, applicant, Map.of("namespace", "demo"))).isFalse();
        // Second invocation with same args requires fresh approval
        assertThat(cachedAdapter.requiresExternalApproval(highRiskTool, applicant, Map.of("namespace", "demo"))).isTrue();

        // 2. Numeric cross-tenant approver ID in createDefinition MUST be rejected
        when(identityDirectory.findUserById(999L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(999L, "other_tenant_user", "", "他租户", 2002L, 900L, true)));
        assertThatThrownBy(() -> workflowService.createDefinition(new SaveProcessDefCommand(
                "cross-tenant-def", "跨租户审批", ApprovalWorkflowService.MODE_OR_SIGN,
                List.of(999L), null, null, "", "ACTIVE", "GENERAL")))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

        // 3. HITL self-approval & HITL transfer-to-applicant MUST be blocked
        registerDef("mcp-self-hitl", "高危自批测试", ApprovalWorkflowService.MODE_OR_SIGN, "[401]");
        activeLookupProcessCode = "mcp-self-hitl";
        WfInstanceView selfHitl = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "mcp-self-hitl", "高危工具自批", ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                "{\"toolName\":\"reset\"}", List.of()));
        Long selfTaskId = selfHitl.tasks().get(0).id();
        assertThatThrownBy(() -> workflowService.approveTask(opsSubject, selfTaskId, "尝试自批"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

        registerDef("mcp-transfer-hitl", "高危转办申请人测试", ApprovalWorkflowService.MODE_OR_SIGN, "[400]");
        activeLookupProcessCode = "mcp-transfer-hitl";
        WfInstanceView transferHitl = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "mcp-transfer-hitl", "高危工具转办", ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                "{\"toolName\":\"reset\"}", List.of()));
        Long adminTaskId = transferHitl.tasks().get(0).id();
        assertThatThrownBy(() -> workflowService.transferTask(superAdminSubject, adminTaskId, 401L, "eng_lead", "转回申请人"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

        // 3b. HITL applicant MUST NOT transfer their own assigned HITL task to another user (anti-self-approval bypass)
        when(identityDirectory.findUserById(405L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(405L, "staff_bob", "", "普通员工Bob", 0L, 101L, true)));
        when(identityDirectory.loadRoleCodes(405L)).thenReturn(List.of("STAFF_MEMBER"));
        assertThatThrownBy(() -> workflowService.transferTask(opsSubject, selfTaskId, 405L, "Bob", "申请人转给下属"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
        // Even an independent approver MUST NOT transfer a HITL task to a low-privilege STAFF_MEMBER
        assertThatThrownBy(() -> workflowService.transferTask(superAdminSubject, adminTaskId, 405L, "Bob", "转给普通员工"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
        // Template *_HITL (e.g. CS_REFUND_HITL) MUST also enforce HITL anti-self-approval
        registerDef("cs-refund-hitl", "退款审批", ApprovalWorkflowService.MODE_OR_SIGN, "[401]");
        activeLookupProcessCode = "cs-refund-hitl";
        WfInstanceView refundHitl = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "cs-refund-hitl", "大额退款审批", "CS_REFUND_HITL", "{\"amount\":5000}", List.of()));
        Long refundTaskId = refundHitl.tasks().get(0).id();
        assertThatThrownBy(() -> workflowService.approveTask(opsSubject, refundTaskId, "尝试自批退款"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

        // 4. Disabling a Step-1 approver or OR_SIGN sibling MUST NOT brick in-flight multi-step approveTask()
        when(identityDirectory.findUserById(403L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(403L, "cfo_lead", "", "财务总监", 0L, 102L, true)));
        String twoStepNodes = "[{\"stepOrder\":1,\"nodeName\":\"初审\",\"approvalMode\":\"OR_SIGN\",\"approverUserIds\":[401]},"
                + "{\"stepOrder\":2,\"nodeName\":\"终审\",\"approvalMode\":\"OR_SIGN\",\"approverUserIds\":[402,403]}]";
        WfProcessDefView twoStepDef = workflowService.createDefinition(new SaveProcessDefCommand(
                "two-step-resilient", "双步骤容错审批", ApprovalWorkflowService.MODE_OR_SIGN,
                List.of(401L), null, twoStepNodes, "测试停用审批人容错", "ACTIVE", "GENERAL"));
        activeLookupProcessCode = "two-step-resilient";
        WfInstanceView runningInst = workflowService.startInstance(superAdminSubject, new StartApprovalCommand(
                "two-step-resilient", "预算审批单", "GENERAL", "{}", List.of()));
        // Deactivate Step-2 sibling 402L while instance is in-flight; Step-1 approval MUST advance to active 403L
        when(identityDirectory.findUserById(402L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(402L, "fin_staff", "", "已离职财务", 0L, 102L, false)));
        Long step1TaskId = runningInst.tasks().get(0).id();
        WfInstanceView step2Inst = workflowService.approveTask(opsSubject, step1TaskId, "初审通过");
        assertThat(step2Inst.currentStep()).isEqualTo(2);
        assertThat(step2Inst.status()).isEqualTo(ApprovalWorkflowService.STATUS_PENDING);
        assertThat(step2Inst.tasks()).anyMatch(t -> Long.valueOf(403L).equals(t.assigneeId())
                && ApprovalWorkflowService.DECISION_PENDING.equals(t.decision()));

        // Deactivate already-finished Step-1 approver 401L; Step-2 active approver 403L MUST still finish approval
        when(identityDirectory.findUserById(401L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(401L, "eng_lead", "", "已离职研发", 0L, 101L, false)));
        AuthSubject cfoSubject = new AuthSubject(
                403L, "cfo_lead", "财务总监", 0L, 102L, Set.of(102L),
                List.of("FIN_MANAGER"), List.of("plugin:workflow:write"), DataScopeLevel.DEPT_ONLY, "WEB");
        Long step2TaskId = step2Inst.tasks().stream()
                .filter(t -> Long.valueOf(403L).equals(t.assigneeId()))
                .findFirst().orElseThrow().id();
        WfInstanceView completedInst = workflowService.approveTask(cfoSubject, step2TaskId, "终审通过");
        assertThat(completedInst.status()).isEqualTo(ApprovalWorkflowService.STATUS_APPROVED);

        // 5. Cross-tenant mismatch on HITL resume MUST fail closed (never fall through to synthetic subject)
        AgentWorkflowService isolatedAgent = mock(AgentWorkflowService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AgentWorkflowService> isolatedAgentProvider = mock(ObjectProvider.class);
        when(isolatedAgentProvider.getIfAvailable()).thenReturn(isolatedAgent);
        @SuppressWarnings("unchecked")
        ObjectProvider<IdentityDirectorySeam> isolatedDirProvider = mock(ObjectProvider.class);
        when(isolatedDirProvider.getIfAvailable()).thenReturn(identityDirectory);
        when(identityDirectory.findUserById(702L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(702L, "tenant_ops", "", "租户运维", 1001L, 201L, true)));
        WorkflowHighRiskToolApprovalAdapter strictAdapter = new WorkflowHighRiskToolApprovalAdapter(
                workflowService, new ObjectMapper(), isolatedDirProvider, isolatedAgentProvider, null);
        WorkflowApprovalCompletedEvent crossTenantEvent = new WorkflowApprovalCompletedEvent(
                this, 309L, "WF-CROSS-TENANT", ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE,
                702L, 2002L, ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                ApprovalWorkflowService.STATUS_APPROVED,
                "{\"toolName\":\"platform.system.reset_cache\",\"workflowRunId\":\"run-cross-2002\"}",
                LocalDateTime.now()
        );
        strictAdapter.onWorkflowApprovalCompleted(crossTenantEvent);
        org.mockito.Mockito.verifyNoInteractions(isolatedAgent);
    }

    @Test
    @DisplayName("withdrawInstance updates parent bf_wf_instance before child bf_wf_task to match task-action lock order")
    void withdrawInstanceLocksParentBeforeChildTasks() {
        registerDef("withdraw-lock-order", "撤回锁序验证", ApprovalWorkflowService.MODE_OR_SIGN, "[400, 401]");
        activeLookupProcessCode = "withdraw-lock-order";

        WfInstanceView started = workflowService.startInstance(opsSubject, new StartApprovalCommand(
                "withdraw-lock-order", "测试撤回锁顺序", "GENERAL", "{}", List.of()));
        assertThat(started.tasks()).hasSize(2);

        org.mockito.Mockito.clearInvocations(instanceMapper, taskMapper);
        WfInstanceView withdrawn = workflowService.withdrawInstance(opsSubject, started.id(), "撤回测试");
        assertThat(withdrawn.status()).isEqualTo(ApprovalWorkflowService.STATUS_WITHDRAWN);

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(instanceMapper, taskMapper);
        inOrder.verify(instanceMapper).updateById(any(WfInstanceEntity.class));
        inOrder.verify(taskMapper, org.mockito.Mockito.atLeastOnce()).updateById(any(WfTaskEntity.class));
    }

    private void registerDef(String code, String name, String mode, String approversJson) {
        WfProcessDefEntity def = new WfProcessDefEntity();
        def.setId(idSeq.incrementAndGet());
        def.setProcessCode(code);
        def.setProcessName(name);
        def.setApprovalMode(mode);
        def.setApproverUserIdsJson(approversJson);
        def.setStatus("ACTIVE");
        processDefsByCode.put(code, def);
    }
}
