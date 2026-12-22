package com.bootfather.module.workflow.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.FormWorkflowTriggerSeam;
import com.bootfather.core.tenant.context.TenantContext;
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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * BootFather 轻量级审批流引擎核心领域服务。
 *
 * <p>原生支持：
 * <ul>
 *   <li>流程模板管理（单步与多步骤串行 {@code nodesJson}，每节点独立支持 {@code OR_SIGN} 或签 / {@code AND_SIGN} 会签）；</li>
 *   <li>审批实例发起与按步骤顺序逐级派发任务（仅当前步骤满足全部条件后才推进至 {@code currentStep + 1}）；</li>
 *   <li>审批通过（或签自动关闭当前步其余待办、会签须当前步全部非转办任务通过）、驳回、退回发起人、转办他人；</li>
 *   <li>高危 AI MCP 工具人工介入审批（{@code businessType = "MCP_HIGH_RISK_TOOL"}）与动态表单审批联动（{@link FormWorkflowTriggerSeam}）。</li>
 * </ul>
 * </p>
 */
@Service
@ConditionalOnProperty(prefix = "bootfather.plugins.workflow", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ApprovalWorkflowService implements FormWorkflowTriggerSeam {

    public static final String MODE_OR_SIGN = "OR_SIGN";
    public static final String MODE_AND_SIGN = "AND_SIGN";
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_RETURNED = "RETURNED";
    public static final String STATUS_WITHDRAWN = "WITHDRAWN";
    public static final String DECISION_PENDING = "PENDING";
    public static final String DECISION_APPROVED = "APPROVED";
    public static final String DECISION_REJECTED = "REJECTED";
    public static final String DECISION_TRANSFERRED = "TRANSFERRED";
    public static final String DECISION_RETURNED = "RETURNED";
    public static final String DECISION_AUTO_CLOSED = "AUTO_CLOSED";
    public static final String MCP_HIGH_RISK_PROCESS_CODE = "mcp-high-risk-approval";
    public static final String MCP_HIGH_RISK_BUSINESS_TYPE = "MCP_HIGH_RISK_TOOL";
    public static final String AI_HITL_SOURCE_TYPE = "AI_HITL";
    public static final String LOWCODE_FORM_BUSINESS_TYPE = "LOWCODE_FORM";

    private static final Set<String> ALLOWED_MODES = Set.of(MODE_OR_SIGN, MODE_AND_SIGN);
    private static final Set<String> ALLOWED_DEF_STATUSES = Set.of("ACTIVE", "DISABLED");
    private static final DateTimeFormatter INSTANCE_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final WfProcessDefMapper processDefMapper;
    private final WfInstanceMapper instanceMapper;
    private final WfTaskMapper taskMapper;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final Map<String, String> processCategoryCache = new ConcurrentHashMap<>();

    public ApprovalWorkflowService(WfProcessDefMapper processDefMapper,
                                   WfInstanceMapper instanceMapper,
                                   WfTaskMapper taskMapper,
                                   ObjectMapper objectMapper) {
        this(processDefMapper, instanceMapper, taskMapper, objectMapper, null, null);
    }

    @Autowired
    public ApprovalWorkflowService(WfProcessDefMapper processDefMapper,
                                   WfInstanceMapper instanceMapper,
                                   WfTaskMapper taskMapper,
                                   ObjectMapper objectMapper,
                                   ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider,
                                   ApplicationEventPublisher eventPublisher) {
        this.processDefMapper = processDefMapper;
        this.instanceMapper = instanceMapper;
        this.taskMapper = taskMapper;
        this.objectMapper = objectMapper;
        this.identityDirectoryProvider = identityDirectoryProvider;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 查询当前租户全部审批流程定义列表。
     *
     * @return 流程定义视图列表
     */
    public List<WfProcessDefView> listDefinitions() {
        return processDefMapper.selectList(new LambdaQueryWrapper<WfProcessDefEntity>()
                        .orderByAsc(WfProcessDefEntity::getId))
                .stream()
                .map(this::toProcessDefView)
                .toList();
    }

    /**
     * 新增审批流程模板定义。
     *
     * @param command 新增流程定义命令
     * @return 新建流程定义视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfProcessDefView createDefinition(SaveProcessDefCommand command) {
        if (command == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "流程定义参数不能为空");
        }
        String code = requireTrimmed(command.processCode(), "processCode 不能为空");
        String name = requireTrimmed(command.processName(), "processName 不能为空");
        Long dup = processDefMapper.selectCount(new LambdaQueryWrapper<WfProcessDefEntity>()
                .eq(WfProcessDefEntity::getProcessCode, code));
        if (dup != null && dup > 0L) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "审批流程编码已存在: " + code);
        }

        String defaultMode = normalizeApprovalMode(command.approvalMode());
        List<WorkflowStepNode> steps;
        if (command.nodesJson() != null && !command.nodesJson().isBlank()) {
            steps = parseAndNormalizeStepNodes(command.nodesJson(), defaultMode, true);
        } else {
            List<Long> approvers = resolveApproverIds(command.approverUserIds(), command.approverUserIdsJson());
            if (approvers.isEmpty()) {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "至少需要配置一位审批人用户 ID");
            }
            steps = List.of(new WorkflowStepNode(1, name, defaultMode, approvers));
        }
        WorkflowStepNode firstStep = steps.get(0);

        WfProcessDefEntity entity = new WfProcessDefEntity();
        entity.setProcessCode(code);
        entity.setProcessName(name);
        entity.setApprovalMode((command.approvalMode() != null && !command.approvalMode().isBlank())
                ? defaultMode : firstStep.approvalMode());
        // 始终与步骤 1 同步 approverUserIdsJson，保持旧单步视图与查询 100% 向后兼容
        entity.setApproverUserIdsJson(serializeJson(firstStep.approverUserIds()));
        entity.setNodesJson(serializeJson(steps));
        entity.setDescription(command.description() == null ? "" : command.description().trim());
        entity.setStatus(normalizeDefStatus(command.status()));
        processDefMapper.insert(entity);
        recordProcessCategory(entity, command.category());
        return toProcessDefView(entity);
    }

    /**
     * 更新指定审批流程模板定义。
     *
     * @param id      流程定义主键
     * @param command 更新命令
     * @return 更新后视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfProcessDefView updateDefinition(Long id, SaveProcessDefCommand command) {
        WfProcessDefEntity entity = requireProcessDef(id);
        if (command == null) {
            return toProcessDefView(entity);
        }
        boolean touchesStructure = (command.approvalMode() != null && !command.approvalMode().isBlank()
                && !normalizeApprovalMode(command.approvalMode()).equals(normalizeApprovalMode(entity.getApprovalMode())))
                || (command.nodesJson() != null && !command.nodesJson().isBlank())
                || (command.approverUserIds() != null && !command.approverUserIds().isEmpty())
                || (command.approverUserIdsJson() != null && !command.approverUserIdsJson().isBlank());
        if (touchesStructure) {
            Long activeInstances = instanceMapper.selectCount(new LambdaQueryWrapper<WfInstanceEntity>()
                    .eq(WfInstanceEntity::getProcessCode, entity.getProcessCode())
                    .eq(WfInstanceEntity::getStatus, STATUS_PENDING));
            if (activeInstances != null && activeInstances > 0L) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "审批流程 [" + entity.getProcessCode() + "] 尚有 " + activeInstances
                                + " 个进行中的审批实例，禁止修改审批节点或会签/或签模式");
            }
        }
        if (command.processName() != null && !command.processName().isBlank()) {
            entity.setProcessName(command.processName().trim());
        }
        if (command.approvalMode() != null && !command.approvalMode().isBlank()) {
            entity.setApprovalMode(normalizeApprovalMode(command.approvalMode()));
        }
        String fallbackMode = normalizeApprovalMode(entity.getApprovalMode());
        if (command.nodesJson() != null && !command.nodesJson().isBlank()) {
            List<WorkflowStepNode> steps = parseAndNormalizeStepNodes(command.nodesJson(), fallbackMode, true);
            entity.setNodesJson(serializeJson(steps));
            entity.setApproverUserIdsJson(serializeJson(steps.get(0).approverUserIds()));
            if (command.approvalMode() == null || command.approvalMode().isBlank()) {
                entity.setApprovalMode(steps.get(0).approvalMode());
            }
        } else if ((command.approverUserIds() != null && !command.approverUserIds().isEmpty())
                || (command.approverUserIdsJson() != null && !command.approverUserIdsJson().isBlank())) {
            List<Long> approvers = resolveApproverIds(command.approverUserIds(), command.approverUserIdsJson());
            if (approvers.isEmpty()) {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "审批人列表不能为空");
            }
            entity.setApproverUserIdsJson(serializeJson(approvers));
            List<WorkflowStepNode> singleStep = List.of(
                    new WorkflowStepNode(1, entity.getProcessName(), fallbackMode, approvers));
            entity.setNodesJson(serializeJson(singleStep));
        }
        if (command.description() != null) {
            entity.setDescription(command.description().trim());
        }
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeDefStatus(command.status()));
        }
        processDefMapper.updateById(entity);
        recordProcessCategory(entity, command.category());
        return toProcessDefView(entity);
    }

    /**
     * 逻辑删除审批流程模板定义。
     *
     * @param id 流程定义主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDefinition(Long id) {
        WfProcessDefEntity entity = requireProcessDef(id);
        Long activeInstances = instanceMapper.selectCount(new LambdaQueryWrapper<WfInstanceEntity>()
                .eq(WfInstanceEntity::getProcessCode, entity.getProcessCode())
                .eq(WfInstanceEntity::getStatus, STATUS_PENDING));
        if (activeInstances != null && activeInstances > 0L) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "审批流程 [" + entity.getProcessCode() + "] 尚有 " + activeInstances + " 个进行中的审批实例，禁止删除定义");
        }
        processDefMapper.deleteById(entity.getId());
        processCategoryCache.remove(categoryCacheKey(entity));
    }

    /**
     * 查询审批实例列表（支持按状态、业务类型筛选，并聚合各实例关联任务明细）。
     *
     * @param status       可选状态过滤
     * @param businessType 可选业务类型过滤
     * @return 审批实例视图列表
     */
    public List<WfInstanceView> listInstances(String status, String businessType) {
        return listInstances(status, businessType, false, null);
    }

    /**
     * 查询审批实例列表（支持按状态、业务类型及“仅我发起”筛选）。
     *
     * @param status       可选状态过滤
     * @param businessType 可选业务类型过滤
     * @param mineOnly     为 {@code true} 时仅返回当前用户发起的实例
     * @param subject      当前认证主体（{@code mineOnly=true} 时必填）
     * @return 审批实例视图列表
     */
    public List<WfInstanceView> listInstances(String status,
                                              String businessType,
                                              Boolean mineOnly,
                                              AuthSubject subject) {
        LambdaQueryWrapper<WfInstanceEntity> wrapper = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            wrapper.eq(WfInstanceEntity::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (businessType != null && !businessType.isBlank()) {
            wrapper.eq(WfInstanceEntity::getBusinessType, businessType.trim().toUpperCase(Locale.ROOT));
        }
        if (Boolean.TRUE.equals(mineOnly) && subject != null && subject.userId() != null) {
            wrapper.eq(WfInstanceEntity::getApplicantId, subject.userId());
        } else if (subject != null && !canViewAllWorkflowInstances(subject)) {
            Long uid = subject.userId() == null ? -1L : subject.userId();
            List<Long> assignedInstanceIds = taskMapper.selectList(new LambdaQueryWrapper<WfTaskEntity>()
                            .select(WfTaskEntity::getInstanceId)
                            .eq(WfTaskEntity::getAssigneeId, uid))
                    .stream()
                    .map(WfTaskEntity::getInstanceId)
                    .filter(id -> id != null && id > 0L)
                    .distinct()
                    .toList();
            wrapper.and(w -> {
                w.eq(WfInstanceEntity::getApplicantId, uid);
                if (!assignedInstanceIds.isEmpty()) {
                    w.or().in(WfInstanceEntity::getId, assignedInstanceIds);
                }
            });
        }
        wrapper.orderByDesc(WfInstanceEntity::getCreatedAt, WfInstanceEntity::getId);
        Page<WfInstanceEntity> page = instanceMapper.selectPage(new Page<>(1, 200, false), wrapper);
        List<WfInstanceEntity> instances = (page != null && page.getRecords() != null)
                ? page.getRecords() : List.of();
        if (instances.isEmpty()) {
            return List.of();
        }
        List<Long> instanceIds = instances.stream().map(WfInstanceEntity::getId).toList();
        List<WfTaskEntity> allTasks = taskMapper.selectList(new LambdaQueryWrapper<WfTaskEntity>()
                .in(WfTaskEntity::getInstanceId, instanceIds)
                .orderByAsc(WfTaskEntity::getId));
        Map<Long, List<WfTaskView>> tasksByInstance = new LinkedHashMap<>();
        for (WfTaskEntity task : allTasks) {
            tasksByInstance.computeIfAbsent(task.getInstanceId(), k -> new ArrayList<>())
                    .add(toTaskView(task));
        }
        return instances.stream()
                .map(inst -> toInstanceView(inst, tasksByInstance.getOrDefault(inst.getId(), List.of())))
                .toList();
    }

    /**
     * 查询当前登录用户的个人审批待办或已办任务清单。
     *
     * @param subject 当前登录主体
     * @param scope   筛选维度：{@code PENDING}（默认，待我审批）或 {@code DONE}（我已办理）
     * @return 任务视图列表
     */
    public List<WfTaskView> listMyTasks(AuthSubject subject, String scope) {
        if (subject == null || subject.userId() == null) {
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED);
        }
        String normalizedScope = (scope == null || scope.isBlank())
                ? "PENDING" : scope.trim().toUpperCase(Locale.ROOT);
        LambdaQueryWrapper<WfTaskEntity> wrapper = new LambdaQueryWrapper<WfTaskEntity>()
                .eq(WfTaskEntity::getAssigneeId, subject.userId());
        if ("DONE".equals(normalizedScope)) {
            wrapper.ne(WfTaskEntity::getDecision, DECISION_PENDING);
        } else if (!"ALL".equals(normalizedScope)) {
            wrapper.eq(WfTaskEntity::getDecision, DECISION_PENDING);
        }
        wrapper.orderByDesc(WfTaskEntity::getCreatedAt, WfTaskEntity::getId);
        return taskMapper.selectList(wrapper).stream()
                .map(this::toTaskView)
                .toList();
    }

    /**
     * 发起人主动撤回尚未办结（{@code PENDING}）的审批实例，并自动关闭该实例下的全部待办任务。
     *
     * @param subject    当前操作主体（须为发起人本人或 {@code SUPER_ADMIN}）
     * @param instanceId 审批实例主键
     * @param comment    撤回原因（可选）
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView withdrawInstance(AuthSubject subject, Long instanceId, String comment) {
        if (subject == null || subject.userId() == null) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "缺少有效操作人身份，无法撤回审批实例");
        }
        WfInstanceEntity instance = requirePendingInstance(instanceId);
        boolean isApplicant = subject.userId().equals(instance.getApplicantId());
        if (!isApplicant && !isSuperAdmin(subject)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "仅审批单发起人本人或超级管理员可撤回该流程");
        }
        LocalDateTime now = LocalDateTime.now();
        String withdrawReason = safeComment(comment, "发起人已主动撤回申请");
        // 统一加锁顺序：先锁父表 bf_wf_instance，再更新子表 bf_wf_task，
        // 与 approve/reject/return/transfer 保持一致以彻底杜绝并发撤回与审批间的 AB-BA 死锁
        instance.setStatus(STATUS_WITHDRAWN);
        instance.setCompletedAt(now);
        assertOptimisticUpdated(instanceMapper.updateById(instance));
        List<WfTaskEntity> allTasks = loadTasks(instance.getId());
        for (WfTaskEntity task : allTasks) {
            if (DECISION_PENDING.equals(task.getDecision())) {
                task.setDecision(DECISION_AUTO_CLOSED);
                task.setDecisionComment(withdrawReason);
                task.setActedAt(now);
                assertOptimisticUpdated(taskMapper.updateById(task));
            }
        }
        publishCompletedEvent(instance);
        return toInstanceView(instance, allTasks.stream().map(this::toTaskView).toList());
    }

    /**
     * 按登录名解析用户 ID（供转办接口按用户名查人时使用）。
     *
     * @param username 登录账号名
     * @return 用户 ID（未匹配返回 {@code null}）
     */
    public Long resolveUserIdByUsername(String username) {
        if (username == null || username.isBlank() || identityDirectoryProvider == null) {
            return null;
        }
        IdentityDirectorySeam directory = identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            return null;
        }
        return directory.findUserByUsername(username.trim(), TenantContext.getTenantId())
                .map(IdentityDirectorySeam.UserCredential::userId)
                .orElse(null);
    }

    /**
     * 查询指定审批实例下的全部审批任务明细。
     *
     * @param instanceId 实例主键
     * @return 任务视图列表
     */
    public List<WfTaskView> listTasksByInstance(Long instanceId) {
        return listTasksByInstance(instanceId, AuthContextHelper.currentSubject().orElse(null));
    }

    /**
     * 查询指定审批实例下的全部审批任务明细（普通用户仅限本人发起或参与办理的实例）。
     *
     * @param instanceId 实例主键
     * @param subject    当前认证主体
     * @return 任务视图列表
     */
    public List<WfTaskView> listTasksByInstance(Long instanceId, AuthSubject subject) {
        WfInstanceEntity instance = requireInstance(instanceId);
        List<WfTaskEntity> tasks = loadTasks(instanceId);
        if (subject != null && !canViewAllWorkflowInstances(subject)) {
            Long uid = subject.userId();
            boolean isParticipant = uid != null && (uid.equals(instance.getApplicantId())
                    || tasks.stream().anyMatch(t -> uid.equals(t.getAssigneeId())));
            if (!isParticipant) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "当前用户无权查看该审批实例的任务明细");
            }
        }
        return tasks.stream().map(this::toTaskView).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Optional<String> startFormApproval(Long applicantId,
                                              String applicantName,
                                              String processCode,
                                              String title,
                                              String payloadJson) {
        if (processCode == null || processCode.isBlank()) {
            return Optional.empty();
        }
        AuthSubject subject = AuthContextHelper.currentSubject()
                .filter(s -> applicantId == null || applicantId.equals(s.userId()))
                .orElseGet(() -> new AuthSubject(
                        applicantId == null ? 0L : applicantId,
                        (applicantName == null || applicantName.isBlank()) ? "system" : applicantName.trim(),
                        (applicantName == null || applicantName.isBlank()) ? "system" : applicantName.trim(),
                        TenantContext.getTenantId(),
                        0L,
                        Set.of(),
                        List.of(),
                        List.of(),
                        DataScopeLevel.SELF_ONLY,
                        "WEB"
                ));
        String resolvedTitle = (title == null || title.isBlank()) ? "动态表单审批: " + processCode.trim() : title.trim();
        WfInstanceView instance = startInstance(subject, new StartApprovalCommand(
                processCode.trim(),
                resolvedTitle,
                LOWCODE_FORM_BUSINESS_TYPE,
                payloadJson,
                List.of()
        ));
        return Optional.ofNullable(instance.instanceNo());
    }

    /**
     * 发起新的审批流程实例，并为流程首步骤的每位审批人生成一条 {@code PENDING} 待办任务。
     *
     * @param subject 当前发起人主体
     * @param command 发起命令
     * @return 新建审批实例视图（含首步骤生成的全部待办任务）
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView startInstance(AuthSubject subject, StartApprovalCommand command) {
        if (command == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "发起审批参数不能为空");
        }
        String processCode = requireTrimmed(command.processCode(), "processCode 不能为空");
        String title = requireTrimmed(command.title(), "审批单标题 title 不能为空");

        WfProcessDefEntity def = processDefMapper.selectOne(new LambdaQueryWrapper<WfProcessDefEntity>()
                .eq(WfProcessDefEntity::getProcessCode, processCode)
                .last("LIMIT 1"));

        List<WorkflowStepNode> steps;
        if (def != null) {
            if ("DISABLED".equalsIgnoreCase(def.getStatus())) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "审批流程定义已停用: " + processCode);
            }
            steps = resolveWorkflowSteps(def, command.overrideApproverIds());
        } else if (MCP_HIGH_RISK_PROCESS_CODE.equals(processCode)) {
            // 为高危 AI 工具审批桥接提供兜底：平台租户(0)可兜底指向超管(400)，非平台租户必须显式指定审批人或先配置租户流程
            List<Long> fallbackApprovers;
            if (command.overrideApproverIds() != null && !command.overrideApproverIds().isEmpty()) {
                fallbackApprovers = deduplicatePositiveIds(command.overrideApproverIds());
            } else {
                long currentTenant = TenantContext.getTenantId() == null ? 0L : TenantContext.getTenantId();
                if (currentTenant != 0L) {
                    throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                            "当前租户尚未配置高危审批流程 [" + MCP_HIGH_RISK_PROCESS_CODE
                                    + "]，请联系租户管理员先创建流程并指定本租户审批人");
                }
                fallbackApprovers = List.of(400L);
            }
            steps = List.of(new WorkflowStepNode(1, "平台超管复核", MODE_OR_SIGN, fallbackApprovers));
        } else {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "审批流程定义不存在: " + processCode);
        }

        if (steps.isEmpty() || steps.get(0).approverUserIds().isEmpty()) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "流程未配置任何有效审批人: " + processCode);
        }
        WorkflowStepNode firstStep = filterDispatchableStep(steps.get(0));

        String businessType = (command.businessType() == null || command.businessType().isBlank())
                ? "GENERAL" : command.businessType().trim().toUpperCase(Locale.ROOT);
        String payloadJson = (command.businessPayloadJson() == null || command.businessPayloadJson().isBlank())
                ? "{}" : command.businessPayloadJson().trim();

        WfInstanceEntity instance = new WfInstanceEntity();
        instance.setInstanceNo(generateInstanceNo());
        instance.setProcessCode(processCode);
        instance.setTitle(truncate(title, 200));
        instance.setApplicantId(subject == null || subject.userId() == null ? 0L : subject.userId());
        instance.setApplicantName(resolveDisplayName(subject));
        instance.setBusinessType(businessType);
        instance.setBusinessPayloadJson(payloadJson);
        instance.setStatus(STATUS_PENDING);
        instance.setCurrentStep(firstStep.stepOrder());
        instance.setCompletedAt(null);
        instanceMapper.insert(instance);

        List<WfTaskEntity> createdTaskEntities = spawnStepTasks(instance.getId(), firstStep);
        List<WfTaskView> createdTasks = createdTaskEntities.stream().map(this::toTaskView).toList();
        return toInstanceView(instance, createdTasks);
    }

    /**
     * 审批通过指定待办任务（严格校验当前主体必须为任务办理人本人或 {@code SUPER_ADMIN}）。
     *
     * @param taskId  待办任务主键
     * @param comment 审批意见
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView approveTask(Long taskId, String comment) {
        return approveTask(AuthContextHelper.requireSubject(), taskId, comment);
    }

    /**
     * 审批通过指定待办任务。
     *
     * <p>状态推进规则：
     * <ul>
     *   <li>{@code OR_SIGN}（或签）：首位审批人通过后立即将实例置为 {@code APPROVED}，并自动关闭其余待办任务；</li>
     *   <li>{@code AND_SIGN}（会签）：仅当全部非 {@code TRANSFERRED} 任务均为 {@code APPROVED} 时，
     *       才将实例置为 {@code APPROVED}。</li>
     * </ul>
     * </p>
     *
     * @param subject 当前审批操作人主体
     * @param taskId  待办任务主键
     * @param comment 审批意见
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView approveTask(AuthSubject subject, Long taskId, String comment) {
        WfTaskEntity task = requirePendingTask(taskId);
        assertTaskAssigneeAuthorized(subject, task);
        WfInstanceEntity instance = requirePendingInstance(task.getInstanceId());
        if (isHitlInstance(instance)
                && subject.userId() != null
                && subject.userId().equals(instance.getApplicantId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "高危 AI / HITL 审批单禁止申请人自批（必须由其他指定审批人或平台超级管理员复核）");
        }
        LocalDateTime now = LocalDateTime.now();

        int activeStep = resolveTaskStepOrder(task, instance.getCurrentStep());
        WfProcessDefEntity def = findProcessDefByCode(instance.getProcessCode());
        if (def == null && !MCP_HIGH_RISK_PROCESS_CODE.equalsIgnoreCase(instance.getProcessCode())) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND,
                    "审批流程定义缺失或已删除，拒绝按默认策略盲批: " + instance.getProcessCode());
        }
        List<WorkflowStepNode> steps = def != null ? resolveWorkflowSteps(def, null) : List.of();
        WorkflowStepNode currentStepNode = findStepNode(steps, activeStep);
        String approvalMode = currentStepNode != null
                ? currentStepNode.approvalMode()
                : resolveProcessApprovalMode(def);

        List<WfTaskEntity> allTasks = new ArrayList<>(loadTasks(instance.getId()));
        for (WfTaskEntity item : allTasks) {
            if (taskId.equals(item.getId())) {
                item.setDecision(DECISION_APPROVED);
                item.setDecisionComment(safeComment(comment, "同意通过"));
                item.setActedAt(now);
            }
        }

        List<WfTaskEntity> currentStepTasks = allTasks.stream()
                .filter(item -> resolveTaskStepOrder(item, 1) == activeStep)
                .toList();

        boolean stepCompleted;
        if (MODE_OR_SIGN.equals(approvalMode)) {
            stepCompleted = true;
        } else {
            stepCompleted = true;
            for (WfTaskEntity item : currentStepTasks) {
                if (DECISION_TRANSFERRED.equals(item.getDecision())) {
                    continue;
                }
                if (!DECISION_APPROVED.equals(item.getDecision())) {
                    stepCompleted = false;
                    break;
                }
            }
        }

        boolean completedNow = false;
        WorkflowStepNode dispatchableNextStep = null;
        if (stepCompleted) {
            WorkflowStepNode nextStep = findStepNode(steps, activeStep + 1);
            if (nextStep != null && !nextStep.approverUserIds().isEmpty()) {
                // 仅在派生下一步待办时校验该步审批人（不对历史已完成步骤重复校验，且 OR_SIGN 容忍停用同级审批人）
                dispatchableNextStep = filterDispatchableStep(nextStep);
                instance.setCurrentStep(dispatchableNextStep.stepOrder());
                instance.setStatus(STATUS_PENDING);
                instance.setCompletedAt(null);
            } else {
                instance.setStatus(STATUS_APPROVED);
                instance.setCompletedAt(now);
                completedNow = true;
            }
        } else {
            instance.setCurrentStep(activeStep);
        }
        // 先以乐观锁推进父实例（抢占单一行锁并串行化并发办理），再更新子任务，彻底消除 OR_SIGN/会签并发 AB-BA 死锁
        instance.setUpdatedAt(now);
        assertOptimisticUpdated(instanceMapper.updateById(instance));

        task.setDecision(DECISION_APPROVED);
        task.setDecisionComment(safeComment(comment, "同意通过"));
        task.setActedAt(now);
        assertOptimisticUpdated(taskMapper.updateById(task));

        if (MODE_OR_SIGN.equals(approvalMode)) {
            closeSiblingPendingTasks(currentStepTasks, taskId, "或签已由其他审批人通过，系统自动关闭", now);
        }
        if (dispatchableNextStep != null) {
            List<WfTaskEntity> nextTasks = spawnStepTasks(instance.getId(), dispatchableNextStep);
            for (WfTaskEntity spawned : nextTasks) {
                boolean present = allTasks.stream()
                        .anyMatch(existing -> spawned.getId() != null && spawned.getId().equals(existing.getId()));
                if (!present) {
                    allTasks.add(spawned);
                }
            }
        }

        if (completedNow) {
            publishCompletedEvent(instance);
        }
        return toInstanceView(instance, allTasks.stream().map(this::toTaskView).toList());
    }

    /**
     * 驳回指定待办任务并终结当前审批实例为 {@code REJECTED}。
     *
     * @param taskId  待办任务主键
     * @param comment 驳回原因
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView rejectTask(Long taskId, String comment) {
        return rejectTask(AuthContextHelper.requireSubject(), taskId, comment);
    }

    /**
     * 驳回指定待办任务并终结当前审批实例为 {@code REJECTED}（严格校验办理人权限并发布办结事件）。
     *
     * @param subject 当前审批操作人主体
     * @param taskId  待办任务主键
     * @param comment 驳回原因
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView rejectTask(AuthSubject subject, Long taskId, String comment) {
        WfTaskEntity task = requirePendingTask(taskId);
        assertTaskAssigneeAuthorized(subject, task);
        WfInstanceEntity instance = requirePendingInstance(task.getInstanceId());
        if (isHitlInstance(instance)
                && subject.userId() != null
                && subject.userId().equals(instance.getApplicantId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "高危 AI / HITL 审批单禁止申请人自批（必须由其他指定审批人或平台超级管理员复核）");
        }
        LocalDateTime now = LocalDateTime.now();

        // 先抢占父实例行锁与乐观锁，防止并发 approve/reject 在子任务行上发生 AB-BA 死锁
        instance.setStatus(STATUS_REJECTED);
        instance.setCompletedAt(now);
        instance.setUpdatedAt(now);
        assertOptimisticUpdated(instanceMapper.updateById(instance));

        task.setDecision(DECISION_REJECTED);
        task.setDecisionComment(safeComment(comment, "审批驳回"));
        task.setActedAt(now);
        assertOptimisticUpdated(taskMapper.updateById(task));

        List<WfTaskEntity> allTasks = loadTasks(instance.getId());
        for (WfTaskEntity item : allTasks) {
            if (taskId.equals(item.getId())) {
                item.setDecision(DECISION_REJECTED);
                item.setDecisionComment(task.getDecisionComment());
                item.setActedAt(now);
            }
        }
        closeSiblingPendingTasks(allTasks, taskId, "流程已被驳回，系统自动关闭其余待办", now);

        publishCompletedEvent(instance);
        return toInstanceView(instance, allTasks.stream().map(this::toTaskView).toList());
    }

    /**
     * 退回指定待办任务至发起人，将实例状态置为 {@code RETURNED}。
     *
     * @param taskId  待办任务主键
     * @param comment 退回说明
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView returnTask(Long taskId, String comment) {
        return returnTask(AuthContextHelper.requireSubject(), taskId, comment);
    }

    /**
     * 退回指定待办任务至发起人，将实例状态置为 {@code RETURNED}（严格校验办理人权限）。
     *
     * @param subject 当前审批操作人主体
     * @param taskId  待办任务主键
     * @param comment 退回说明
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView returnTask(AuthSubject subject, Long taskId, String comment) {
        WfTaskEntity task = requirePendingTask(taskId);
        assertTaskAssigneeAuthorized(subject, task);
        WfInstanceEntity instance = requirePendingInstance(task.getInstanceId());
        if (isHitlInstance(instance)
                && subject.userId() != null
                && subject.userId().equals(instance.getApplicantId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "高危 AI / HITL 审批单禁止申请人自批（必须由其他指定审批人或平台超级管理员复核）");
        }
        LocalDateTime now = LocalDateTime.now();

        // 先抢占父实例行锁与乐观锁，防止并发办理在子任务行上发生 AB-BA 死锁
        instance.setStatus(STATUS_RETURNED);
        instance.setCompletedAt(now);
        instance.setUpdatedAt(now);
        assertOptimisticUpdated(instanceMapper.updateById(instance));

        task.setDecision(DECISION_RETURNED);
        task.setDecisionComment(safeComment(comment, "退回发起人补充材料"));
        task.setActedAt(now);
        assertOptimisticUpdated(taskMapper.updateById(task));

        List<WfTaskEntity> allTasks = loadTasks(instance.getId());
        for (WfTaskEntity item : allTasks) {
            if (taskId.equals(item.getId())) {
                item.setDecision(DECISION_RETURNED);
                item.setDecisionComment(task.getDecisionComment());
                item.setActedAt(now);
            }
        }
        closeSiblingPendingTasks(allTasks, taskId, "流程已退回发起人，系统自动关闭其余待办", now);

        publishCompletedEvent(instance);
        return toInstanceView(instance, allTasks.stream().map(this::toTaskView).toList());
    }

    /**
     * 将待办任务转办给新审批人：原任务标记 {@code TRANSFERRED}，并为目标审批人派生新的 {@code PENDING} 任务。
     *
     * @param taskId         原待办任务主键
     * @param targetUserId   目标接收审批人用户 ID
     * @param targetUserName 目标接收审批人显示名称（可为空）
     * @param comment        转办说明
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView transferTask(Long taskId, Long targetUserId, String targetUserName, String comment) {
        return transferTask(AuthContextHelper.requireSubject(), taskId, targetUserId, targetUserName, comment);
    }

    /**
     * 将待办任务转办给新审批人（严格校验办理人权限）。
     *
     * @param subject        当前审批操作人主体
     * @param taskId         原待办任务主键
     * @param targetUserId   目标接收审批人用户 ID
     * @param targetUserName 目标接收审批人显示名称（可为空）
     * @param comment        转办说明
     * @return 更新后的审批实例视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WfInstanceView transferTask(AuthSubject subject,
                                       Long taskId,
                                       Long targetUserId,
                                       String targetUserName,
                                       String comment) {
        if (targetUserId == null || targetUserId <= 0L) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "转办目标审批人 targetUserId 必须为正整数");
        }
        WfTaskEntity task = requirePendingTask(taskId);
        assertTaskAssigneeAuthorized(subject, task);
        WfInstanceEntity instance = requirePendingInstance(task.getInstanceId());
        if (targetUserId.equals(task.getAssigneeId())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不能将任务转办给当前办理人自己");
        }
        if (isHitlInstance(instance)) {
            if (subject.userId() != null && subject.userId().equals(instance.getApplicantId())) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "高危 AI / HITL 审批任务禁止由原申请人自行转办，防借他人绕过自批禁令");
            }
            if (targetUserId.equals(instance.getApplicantId())) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "高危 AI / HITL 审批任务禁止转办给原申请人，防绕过人工审批防线");
            }
        }
        assertApproverInCurrentTenant(targetUserId);
        if (isHitlInstance(instance)) {
            assertHitlTargetApproverRole(targetUserId);
        }
        int targetStepOrder = task.getStepOrder() == null ? 1 : task.getStepOrder();
        List<WfTaskEntity> existingTasks = loadTasks(instance.getId());
        boolean duplicateInStep = existingTasks.stream().anyMatch(t ->
                resolveTaskStepOrder(t, 1) == targetStepOrder
                        && targetUserId.equals(t.getAssigneeId())
                        && (DECISION_PENDING.equals(t.getDecision()) || DECISION_APPROVED.equals(t.getDecision())));
        if (duplicateInStep) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "目标审批人已在当前步骤任务列表中（待办或已通过），请勿重复转办");
        }

        LocalDateTime now = LocalDateTime.now();
        // 优先使用身份目录权威显示名，防止调用方伪造审计记录中的 targetUserName
        String authoritativeName = resolveAuthoritativeAssigneeName(targetUserId);
        String resolvedTargetName = !authoritativeName.isBlank()
                ? authoritativeName
                : (targetUserName != null && !targetUserName.isBlank()
                        ? targetUserName.trim() : defaultAssigneeName(targetUserId));

        // 同步推进实例版本在前，与并发的终态办结形成乐观锁互斥并消除 AB-BA 死锁
        instance.setUpdatedAt(now);
        assertOptimisticUpdated(instanceMapper.updateById(instance));
        task.setDecision(DECISION_TRANSFERRED);
        task.setDecisionComment(safeComment(comment, "已转办至 " + resolvedTargetName));
        task.setActedAt(now);
        assertOptimisticUpdated(taskMapper.updateById(task));

        WfTaskEntity delegated = new WfTaskEntity();
        delegated.setInstanceId(instance.getId());
        delegated.setStepOrder(task.getStepOrder() == null ? 1 : task.getStepOrder());
        delegated.setStepName(task.getStepName() == null ? "" : task.getStepName());
        delegated.setAssigneeId(targetUserId);
        delegated.setAssigneeName(resolvedTargetName);
        delegated.setDecision(DECISION_PENDING);
        delegated.setDecisionComment("");
        delegated.setActedAt(null);
        taskMapper.insert(delegated);

        List<WfTaskEntity> refreshedTasks = new ArrayList<>(loadTasks(instance.getId()));
        boolean hasDelegated = refreshedTasks.stream().anyMatch(t ->
                delegated.getId() != null && delegated.getId().equals(t.getId()));
        if (!hasDelegated) {
            refreshedTasks.add(delegated);
        }
        return toInstanceView(instance, refreshedTasks.stream().map(this::toTaskView).toList());
    }

    private void assertTaskAssigneeAuthorized(AuthSubject subject, WfTaskEntity task) {
        if (subject == null || subject.userId() == null) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "缺少有效审批操作人身份，禁止越权办理");
        }
        boolean isAssignee = subject.userId().equals(task.getAssigneeId());
        if (!isAssignee && !isSuperAdmin(subject)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "当前用户无权办理该审批任务（仅任务指定审批人或超级管理员可操作）");
        }
    }

    private boolean canViewAllWorkflowInstances(AuthSubject subject) {
        if (subject == null) {
            return false;
        }
        if (isSuperAdmin(subject)) {
            return true;
        }
        if (subject.roles() != null && subject.roles().stream()
                .anyMatch(r -> "TENANT_ADMIN".equalsIgnoreCase(r))) {
            return true;
        }
        return subject.permissions() != null
                && (subject.permissions().contains("*") || subject.permissions().contains("plugin:workflow:write"));
    }

    private boolean isSuperAdmin(AuthSubject subject) {
        return subject != null
                && Long.valueOf(0L).equals(subject.tenantId())
                && subject.roles() != null
                && subject.roles().contains("SUPER_ADMIN");
    }

    private boolean isHitlInstance(WfInstanceEntity instance) {
        if (instance == null) {
            return false;
        }
        String bizType = instance.getBusinessType();
        return MCP_HIGH_RISK_BUSINESS_TYPE.equalsIgnoreCase(bizType)
                || AI_HITL_SOURCE_TYPE.equalsIgnoreCase(bizType)
                || (bizType != null && bizType.toUpperCase(Locale.ROOT).endsWith("_HITL"))
                || MCP_HIGH_RISK_PROCESS_CODE.equalsIgnoreCase(instance.getProcessCode());
    }

    private void assertHitlTargetApproverRole(Long targetUserId) {
        if (targetUserId == null || identityDirectoryProvider == null) {
            return;
        }
        IdentityDirectorySeam directory = identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            return;
        }
        List<String> roles = directory.loadRoleCodes(targetUserId);
        boolean privileged = roles != null && roles.stream().anyMatch(r ->
                "SUPER_ADMIN".equalsIgnoreCase(r)
                        || "TENANT_ADMIN".equalsIgnoreCase(r)
                        || "DEPT_MANAGER".equalsIgnoreCase(r));
        if (!privileged) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "高危 AI / HITL 审批任务仅允许转办给具备审批管理角色的负责人（SUPER_ADMIN / TENANT_ADMIN / DEPT_MANAGER）");
        }
    }

    private String resolveAuthoritativeAssigneeName(Long userId) {
        if (userId == null || identityDirectoryProvider == null) {
            return "";
        }
        IdentityDirectorySeam directory = identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            return "";
        }
        return directory.findUserById(userId)
                .map(c -> c.displayName() != null && !c.displayName().isBlank() ? c.displayName().trim() : c.username())
                .orElse("");
    }

    private void publishCompletedEvent(WfInstanceEntity instance) {
        if (eventPublisher == null || instance == null) {
            return;
        }
        Long tenantId = instance.getTenantId() != null ? instance.getTenantId() : TenantContext.getTenantId();
        eventPublisher.publishEvent(new WorkflowApprovalCompletedEvent(
                this,
                instance.getId(),
                instance.getInstanceNo(),
                instance.getProcessCode(),
                instance.getApplicantId(),
                tenantId,
                instance.getBusinessType(),
                instance.getStatus(),
                instance.getBusinessPayloadJson(),
                instance.getCompletedAt()
        ));
    }

    private void closeSiblingPendingTasks(List<WfTaskEntity> allTasks,
                                          Long actedTaskId,
                                          String reason,
                                          LocalDateTime now) {
        for (WfTaskEntity sibling : allTasks) {
            if (!actedTaskId.equals(sibling.getId()) && DECISION_PENDING.equals(sibling.getDecision())) {
                sibling.setDecision(DECISION_AUTO_CLOSED);
                sibling.setDecisionComment(reason);
                sibling.setActedAt(now);
                assertOptimisticUpdated(taskMapper.updateById(sibling));
            }
        }
    }

    private WfProcessDefEntity findProcessDefByCode(String processCode) {
        if (processCode == null || processCode.isBlank()) {
            return null;
        }
        return processDefMapper.selectOne(new LambdaQueryWrapper<WfProcessDefEntity>()
                .eq(WfProcessDefEntity::getProcessCode, processCode)
                .last("LIMIT 1"));
    }

    private String resolveProcessApprovalMode(WfProcessDefEntity def) {
        if (def == null || def.getApprovalMode() == null || def.getApprovalMode().isBlank()) {
            return MODE_OR_SIGN;
        }
        return MODE_AND_SIGN.equalsIgnoreCase(def.getApprovalMode().trim()) ? MODE_AND_SIGN : MODE_OR_SIGN;
    }

    private List<WorkflowStepNode> resolveWorkflowSteps(WfProcessDefEntity def, List<Long> overrideApproverIds) {
        String defaultMode = resolveProcessApprovalMode(def);
        String defaultName = (def != null && def.getProcessName() != null && !def.getProcessName().isBlank())
                ? def.getProcessName().trim() : "审批节点";
        if (overrideApproverIds != null && !overrideApproverIds.isEmpty()) {
            return List.of(new WorkflowStepNode(1, defaultName, defaultMode,
                    deduplicatePositiveIds(overrideApproverIds)));
        }
        if (def != null && def.getNodesJson() != null && !def.getNodesJson().isBlank()) {
            return parseAndNormalizeStepNodes(def.getNodesJson(), defaultMode, false);
        }
        List<Long> approvers = def == null ? List.of() : parseApproverIdsJson(def.getApproverUserIdsJson());
        if (approvers.isEmpty()) {
            return List.of();
        }
        return List.of(new WorkflowStepNode(1, defaultName, defaultMode, approvers));
    }

    /**
     * 解析并归一化多步骤审批节点定义，同时兼容前端可视化格式（{@code nodeName / assignees / approvalMode}）
     * 与后端标准格式（{@code stepOrder / nodeName / approvalMode / approverUserIds}）。
     */
    private List<WorkflowStepNode> parseAndNormalizeStepNodes(String rawNodesJson,
                                                              String defaultMode,
                                                              boolean validateApprovers) {
        try {
            JsonNode root = objectMapper.readTree(rawNodesJson);
            JsonNode arrayNode = root.isArray() ? root : root.path("nodes");
            if (!arrayNode.isArray() || arrayNode.isEmpty()) {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "nodesJson 必须为非空审批节点数组");
            }
            List<WorkflowStepNode> parsed = new ArrayList<>();
            int seq = 0;
            for (JsonNode item : arrayNode) {
                seq++;
                if (!item.isObject()) {
                    throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "nodesJson 中每个审批节点必须为对象");
                }
                int explicitOrder = item.path("stepOrder").asInt(seq);
                int order = explicitOrder > 0 ? explicitOrder : seq;
                String nodeName = firstNonBlankNodeText(item, "nodeName", "stepName", "name");
                if (nodeName.isBlank()) {
                    nodeName = "步骤 " + order;
                }
                String rawMode = item.path("approvalMode").asString("");
                String mode = rawMode.isBlank() ? normalizeApprovalMode(defaultMode) : normalizeApprovalMode(rawMode);
                List<Long> approverIds = extractNodeApproverIds(item, nodeName, validateApprovers);
                if (approverIds.isEmpty()) {
                    throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                            "审批节点 [" + nodeName + "] 至少需要配置一位有效审批人");
                }
                parsed.add(new WorkflowStepNode(order, truncate(nodeName, 128), mode, approverIds));
            }
            parsed.sort(Comparator.comparingInt(WorkflowStepNode::stepOrder));
            List<WorkflowStepNode> normalized = new ArrayList<>(parsed.size());
            for (int i = 0; i < parsed.size(); i++) {
                WorkflowStepNode item = parsed.get(i);
                normalized.add(new WorkflowStepNode(i + 1, item.nodeName(), item.approvalMode(), item.approverUserIds()));
            }
            return List.copyOf(normalized);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "解析审批节点 nodesJson 失败: " + ex.getMessage(), ex);
        }
    }

    private List<Long> extractNodeApproverIds(JsonNode item, String nodeName, boolean validateApprovers) {
        JsonNode candidate = item.has("approverUserIds") ? item.get("approverUserIds")
                : (item.has("assignees") ? item.get("assignees") : item.get("approvers"));
        if (candidate == null || candidate.isNull() || candidate.isMissingNode()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        if (candidate.isArray()) {
            for (JsonNode elem : candidate) {
                resolveSingleApproverToken(elem, nodeName, ids, validateApprovers);
            }
        } else if (candidate.isString()) {
            String raw = candidate.asString("");
            for (String token : raw.split("[,，\\s]+")) {
                if (!token.isBlank()) {
                    ids.add(resolveApproverTokenString(token.trim(), nodeName, validateApprovers));
                }
            }
        } else if (candidate.isNumber()) {
            long uid = candidate.asLong();
            if (validateApprovers) {
                assertApproverInCurrentTenant(uid);
            }
            ids.add(uid);
        }
        return deduplicatePositiveIds(ids);
    }

    private void resolveSingleApproverToken(JsonNode elem,
                                            String nodeName,
                                            List<Long> target,
                                            boolean validateApprovers) {
        if (elem == null || elem.isNull()) {
            return;
        }
        if (elem.isNumber()) {
            long uid = elem.asLong();
            if (validateApprovers) {
                assertApproverInCurrentTenant(uid);
            }
            target.add(uid);
        } else if (elem.isObject() && elem.has("userId")) {
            long uid = elem.path("userId").asLong();
            if (validateApprovers) {
                assertApproverInCurrentTenant(uid);
            }
            target.add(uid);
        } else if (elem.isString()) {
            String text = elem.asString("").trim();
            if (!text.isEmpty()) {
                target.add(resolveApproverTokenString(text, nodeName, validateApprovers));
            }
        }
    }

    private Long resolveApproverTokenString(String token, String nodeName, boolean validateApprovers) {
        try {
            long numeric = Long.parseLong(token);
            if (numeric > 0L) {
                if (validateApprovers) {
                    assertApproverInCurrentTenant(numeric);
                }
                return numeric;
            }
        } catch (NumberFormatException ignored) {
            // Fall through to username directory lookup
        }
        Long resolved = resolveUserIdByUsername(token);
        if (resolved == null || resolved <= 0L) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "审批节点 [" + nodeName + "] 无法解析审批人账号或 ID: " + token);
        }
        if (validateApprovers) {
            assertApproverInCurrentTenant(resolved);
        }
        return resolved;
    }

    /**
     * 派发目标步骤待办前校验该步审批人归属与在职状态：
     * <ul>
     *   <li>跨租户审批人一律 {@code AUTH_FORBIDDEN} 拦截；</li>
     *   <li>{@code OR_SIGN} 容忍部分停用同级审批人，只要剩余 >= 1 位在职审批人即可推进；</li>
     *   <li>{@code AND_SIGN} 要求该步全部审批人均为在职，否则明确报错提示管理员调整流程。</li>
     * </ul>
     */
    private WorkflowStepNode filterDispatchableStep(WorkflowStepNode step) {
        if (step == null || step.approverUserIds().isEmpty() || identityDirectoryProvider == null) {
            return step;
        }
        IdentityDirectorySeam directory = identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            return step;
        }
        long currentTenant = TenantContext.getTenantId() == null ? 0L : TenantContext.getTenantId();
        boolean isOrSign = MODE_OR_SIGN.equals(normalizeApprovalMode(step.approvalMode()));
        List<Long> activeApprovers = new ArrayList<>();
        for (Long uid : step.approverUserIds()) {
            var credOpt = directory.findUserById(uid);
            if (credOpt.isEmpty()) {
                if (!isOrSign) {
                    throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                            "审批节点 [" + step.nodeName() + "] 的会签审批人不存在: " + uid);
                }
                continue;
            }
            long userTenant = credOpt.get().tenantId() == null ? 0L : credOpt.get().tenantId();
            if (userTenant != currentTenant) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止跨租户指定其他租户用户作为审批人: " + uid);
            }
            if (!credOpt.get().active()) {
                if (!isOrSign) {
                    throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                            "审批节点 [" + step.nodeName() + "] 的会签审批人已被停用: " + uid);
                }
                continue;
            }
            activeApprovers.add(uid);
        }
        if (activeApprovers.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "审批节点 [" + step.nodeName() + "] 已无可用的在职审批人，请联系管理员更新流程或转办");
        }
        return new WorkflowStepNode(step.stepOrder(), step.nodeName(), step.approvalMode(), List.copyOf(activeApprovers));
    }

    private void assertApproverInCurrentTenant(Long userId) {
        if (userId == null || userId <= 0L || identityDirectoryProvider == null) {
            return;
        }
        IdentityDirectorySeam directory = identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            return;
        }
        long currentTenant = TenantContext.getTenantId() == null ? 0L : TenantContext.getTenantId();
        var credOpt = directory.findUserById(userId);
        if (credOpt.isEmpty() || !credOpt.get().active()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "指定的审批人不存在或已被停用: " + userId);
        }
        long userTenant = credOpt.get().tenantId() == null ? 0L : credOpt.get().tenantId();
        if (userTenant != currentTenant) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止跨租户指定其他租户用户作为审批人: " + userId);
        }
    }

    private void assertOptimisticUpdated(int affectedRows) {
        if (affectedRows != 1) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "审批状态已并发变更，请刷新后重试");
        }
    }

    private String firstNonBlankNodeText(JsonNode node, String... keys) {
        for (String key : keys) {
            String val = node.path(key).asString("");
            if (!val.isBlank()) {
                return val.trim();
            }
        }
        return "";
    }

    private WorkflowStepNode findStepNode(List<WorkflowStepNode> steps, int stepOrder) {
        if (steps == null) {
            return null;
        }
        for (WorkflowStepNode step : steps) {
            if (step.stepOrder() == stepOrder) {
                return step;
            }
        }
        return null;
    }

    private int resolveTaskStepOrder(WfTaskEntity task, Integer fallbackStep) {
        if (task != null && task.getStepOrder() != null && task.getStepOrder() > 0) {
            return task.getStepOrder();
        }
        return (fallbackStep != null && fallbackStep > 0) ? fallbackStep : 1;
    }

    private List<WfTaskEntity> spawnStepTasks(Long instanceId, WorkflowStepNode step) {
        List<WfTaskEntity> created = new ArrayList<>(step.approverUserIds().size());
        for (Long approverId : step.approverUserIds()) {
            WfTaskEntity task = new WfTaskEntity();
            task.setInstanceId(instanceId);
            task.setStepOrder(step.stepOrder());
            task.setStepName(truncate(step.nodeName(), 128));
            task.setAssigneeId(approverId);
            task.setAssigneeName(defaultAssigneeName(approverId));
            task.setDecision(DECISION_PENDING);
            task.setDecisionComment("");
            task.setActedAt(null);
            taskMapper.insert(task);
            created.add(task);
        }
        return created;
    }

    private List<WfTaskEntity> loadTasks(Long instanceId) {
        return taskMapper.selectList(new LambdaQueryWrapper<WfTaskEntity>()
                .eq(WfTaskEntity::getInstanceId, instanceId)
                .orderByAsc(WfTaskEntity::getId));
    }

    private WfProcessDefEntity requireProcessDef(Long id) {
        WfProcessDefEntity entity = processDefMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "审批流程定义不存在: " + id);
        }
        return entity;
    }

    private WfInstanceEntity requireInstance(Long id) {
        WfInstanceEntity entity = instanceMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "审批实例不存在: " + id);
        }
        return entity;
    }

    private WfInstanceEntity requirePendingInstance(Long id) {
        WfInstanceEntity entity = requireInstance(id);
        if (!STATUS_PENDING.equals(entity.getStatus())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "当前审批实例已处于终态 [" + entity.getStatus() + "]，无法继续办理");
        }
        return entity;
    }

    private WfTaskEntity requirePendingTask(Long taskId) {
        WfTaskEntity task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "审批任务不存在: " + taskId);
        }
        if (!DECISION_PENDING.equals(task.getDecision())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "审批任务已处理（当前状态: " + task.getDecision() + "），禁止重复操作");
        }
        return task;
    }

    private List<Long> resolveApproverIds(List<Long> directList, String rawJson) {
        List<Long> resolved = (directList != null && !directList.isEmpty())
                ? deduplicatePositiveIds(directList)
                : parseApproverIdsJson(rawJson);
        for (Long uid : resolved) {
            assertApproverInCurrentTenant(uid);
        }
        return resolved;
    }

    private List<Long> parseApproverIdsJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            if (!root.isArray()) {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                        "approverUserIdsJson 必须为 JSON 数组，例如 [400, 401]");
            }
            List<Long> parsed = new ArrayList<>();
            for (JsonNode node : root) {
                if (node.isNumber()) {
                    parsed.add(node.asLong());
                } else if (node.isObject() && node.has("userId")) {
                    parsed.add(node.path("userId").asLong());
                } else if (node.isString()) {
                    parsed.add(Long.parseLong(node.asString().trim()));
                }
            }
            return deduplicatePositiveIds(parsed);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "解析 approverUserIdsJson 失败: " + ex.getMessage(), ex);
        }
    }

    private List<Long> deduplicatePositiveIds(List<Long> ids) {
        Set<Long> unique = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null && id > 0L) {
                unique.add(id);
            }
        }
        return List.copyOf(unique);
    }

    private WfProcessDefView toProcessDefView(WfProcessDefEntity entity) {
        List<Long> approvers;
        try {
            approvers = parseApproverIdsJson(entity.getApproverUserIdsJson());
        } catch (Exception ignored) {
            approvers = List.of();
        }
        return new WfProcessDefView(
                entity.getId(),
                entity.getProcessCode(),
                entity.getProcessName(),
                resolveProcessCategory(entity),
                entity.getApprovalMode(),
                approvers,
                entity.getApproverUserIdsJson(),
                entity.getNodesJson(),
                entity.getDescription(),
                entity.getStatus(),
                !"DISABLED".equalsIgnoreCase(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private WfInstanceView toInstanceView(WfInstanceEntity entity, List<WfTaskView> tasks) {
        boolean isAiHitl = MCP_HIGH_RISK_BUSINESS_TYPE.equalsIgnoreCase(entity.getBusinessType())
                || AI_HITL_SOURCE_TYPE.equalsIgnoreCase(entity.getBusinessType());
        return new WfInstanceView(
                entity.getId(),
                entity.getInstanceNo(),
                entity.getProcessCode(),
                entity.getTitle(),
                entity.getApplicantId(),
                entity.getApplicantName(),
                entity.getApplicantName(),
                entity.getBusinessType(),
                entity.getBusinessType(),
                isAiHitl,
                entity.getBusinessPayloadJson(),
                entity.getBusinessPayloadJson(),
                entity.getStatus(),
                entity.getCurrentStep() == null ? 1 : entity.getCurrentStep(),
                entity.getCompletedAt(),
                entity.getCreatedAt(),
                tasks == null ? List.of() : tasks
        );
    }

    private WfTaskView toTaskView(WfTaskEntity entity) {
        int stepOrder = (entity.getStepOrder() == null || entity.getStepOrder() <= 0) ? 1 : entity.getStepOrder();
        String stepName = entity.getStepName() == null ? "" : entity.getStepName();
        return new WfTaskView(
                entity.getId(),
                entity.getInstanceId(),
                stepOrder,
                stepName,
                stepName,
                entity.getAssigneeId(),
                entity.getAssigneeName(),
                entity.getDecision(),
                entity.getDecision(),
                entity.getDecisionComment(),
                entity.getActedAt(),
                entity.getCreatedAt()
        );
    }

    /**
     * 规范化后的多步骤审批节点契约。
     */
    public record WorkflowStepNode(
            int stepOrder,
            String nodeName,
            String approvalMode,
            List<Long> approverUserIds
    ) {
    }

    private void recordProcessCategory(WfProcessDefEntity entity, String rawCategory) {
        if (entity == null || rawCategory == null || rawCategory.isBlank()) {
            return;
        }
        processCategoryCache.put(categoryCacheKey(entity), truncate(rawCategory.trim().toUpperCase(Locale.ROOT), 64));
    }

    private String resolveProcessCategory(WfProcessDefEntity entity) {
        if (entity == null) {
            return "GENERAL";
        }
        String cached = processCategoryCache.get(categoryCacheKey(entity));
        if (cached != null && !cached.isBlank()) {
            return cached;
        }
        String code = entity.getProcessCode() == null ? "" : entity.getProcessCode().toLowerCase(Locale.ROOT);
        if (code.contains("mcp") || code.contains("ai") || code.contains("hitl")) {
            return "AI_GOVERNANCE";
        }
        if (code.contains("form")) {
            return "LOWCODE_FORM";
        }
        return "GENERAL";
    }

    private String categoryCacheKey(WfProcessDefEntity entity) {
        Long tenantId = entity.getTenantId() != null ? entity.getTenantId() : TenantContext.getTenantId();
        String code = entity.getProcessCode() == null ? "" : entity.getProcessCode().trim().toLowerCase(Locale.ROOT);
        return tenantId + ":" + code;
    }

    private String generateInstanceNo() {
        String datePart = INSTANCE_DATE_FMT.format(LocalDateTime.now());
        String randomPart = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "WF-" + datePart + "-" + randomPart;
    }

    private String normalizeApprovalMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return MODE_OR_SIGN;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_MODES.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的审批模式（仅支持 OR_SIGN / AND_SIGN）: " + raw);
        }
        return normalized;
    }

    private String normalizeDefStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return "ACTIVE";
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_DEF_STATUSES.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不支持的流程状态: " + raw);
        }
        return normalized;
    }

    private String resolveDisplayName(AuthSubject subject) {
        if (subject == null) {
            return "system";
        }
        if (subject.displayName() != null && !subject.displayName().isBlank()) {
            return subject.displayName();
        }
        return subject.username() == null ? "unknown" : subject.username();
    }

    private String defaultAssigneeName(Long userId) {
        if (userId == null) {
            return "未知审批人";
        }
        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory != null) {
            long currentTenant = TenantContext.getTenantId() == null ? 0L : TenantContext.getTenantId();
            var credOpt = directory.findUserById(userId);
            if (credOpt.isPresent()) {
                IdentityDirectorySeam.UserCredential cred = credOpt.get();
                long userTenant = cred.tenantId() == null ? 0L : cred.tenantId();
                // 仅回显同租户用户真实姓名，防止跨租户泄露平台管理员姓名
                if (userTenant == currentTenant) {
                    if (cred.displayName() != null && !cred.displayName().isBlank()) {
                        return cred.displayName().trim();
                    }
                    if (cred.username() != null && !cred.username().isBlank()) {
                        return cred.username().trim();
                    }
                }
            }
        }
        return "审批人#" + userId;
    }

    private String safeComment(String comment, String fallback) {
        if (comment == null || comment.isBlank()) {
            return fallback;
        }
        return truncate(comment.trim(), 500);
    }

    private String requireTrimmed(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    private String serializeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "审批配置序列化失败: " + ex.getMessage(), ex);
        }
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }
}
