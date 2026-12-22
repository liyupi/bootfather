package com.bootfather.module.workflow.adapter;

import com.bootfather.core.ai.agent.service.AgentWorkflowService;
import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.ai.mcp.seam.HighRiskToolApprovalSeam;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.workflow.event.WorkflowApprovalCompletedEvent;
import com.bootfather.module.workflow.model.StartApprovalCommand;
import com.bootfather.module.workflow.model.WfInstanceView;
import com.bootfather.module.workflow.service.ApprovalWorkflowService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 高危 AI MCP 工具人工介入（Human-in-the-Loop）审批桥接适配器。
 *
 * <p>通过实现 {@code bootfather-core-ai} 暴露的 {@link HighRiskToolApprovalSeam} 能力缝隙并声明
 * {@code @Primary}，在启用 {@code bootfather-module-workflow} 插件时自动接管高危 MCP 工具审批：
 * 非超级管理员调用 {@code requireApproval=true} 工具时自动阻塞并在 {@code bf_wf_instance} 中生成
 * 真实审批单（{@code businessType = "MCP_HIGH_RISK_TOOL"}）返回唯一流水号 {@code instanceNo}；
 * 审批通过且载荷携带 {@code workflowRunId} 时自动触发 {@link AgentWorkflowService#resumeRun} 恢复暂停的
 * {@code HUMAN_APPROVAL} 检查点，并落库真实语义的 {@code MCP_HITL_APPROVED} 审计事件。</p>
 */
@Component
@Primary
@ConditionalOnProperty(prefix = "bootfather.plugins.workflow", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WorkflowHighRiskToolApprovalAdapter implements HighRiskToolApprovalSeam {

    private static final Logger log = LoggerFactory.getLogger(WorkflowHighRiskToolApprovalAdapter.class);
    private static final Duration APPROVAL_GRANT_TTL = Duration.ofMinutes(15);
    private static final String APPROVAL_GRANT_PREFIX = "mcp:approved:";

    private final ApprovalWorkflowService workflowService;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider;
    private final ObjectProvider<AgentWorkflowService> agentWorkflowServiceProvider;
    private final ObjectProvider<MultiLevelCacheService> cacheServiceProvider;
    private final Map<String, Instant> localApprovalGrants = new ConcurrentHashMap<>();

    public WorkflowHighRiskToolApprovalAdapter(ApprovalWorkflowService workflowService, ObjectMapper objectMapper) {
        this(workflowService, objectMapper, null, null, null);
    }

    public WorkflowHighRiskToolApprovalAdapter(ApprovalWorkflowService workflowService,
                                               ObjectMapper objectMapper,
                                               ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider) {
        this(workflowService, objectMapper, identityDirectoryProvider, null, null);
    }

    public WorkflowHighRiskToolApprovalAdapter(ApprovalWorkflowService workflowService,
                                               ObjectMapper objectMapper,
                                               ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider,
                                               ObjectProvider<AgentWorkflowService> agentWorkflowServiceProvider) {
        this(workflowService, objectMapper, identityDirectoryProvider, agentWorkflowServiceProvider, null);
    }

    @Autowired
    public WorkflowHighRiskToolApprovalAdapter(ApprovalWorkflowService workflowService,
                                               ObjectMapper objectMapper,
                                               ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider,
                                               ObjectProvider<AgentWorkflowService> agentWorkflowServiceProvider,
                                               ObjectProvider<MultiLevelCacheService> cacheServiceProvider) {
        this.workflowService = workflowService;
        this.objectMapper = objectMapper;
        this.identityDirectoryProvider = identityDirectoryProvider;
        this.agentWorkflowServiceProvider = agentWorkflowServiceProvider;
        this.cacheServiceProvider = cacheServiceProvider;
    }

    @Override
    public boolean requiresExternalApproval(McpToolDescriptor descriptor,
                                            AuthSubject subject,
                                            Map<String, Object> args) {
        if (descriptor == null || !descriptor.requireApproval()) {
            return false;
        }
        // 仅平台根租户(tenantId=0)的 SUPER_ADMIN 拥有紧急 Break-Glass 放行权，严禁租户内同名角色绕过审批
        if (isPlatformSuperAdmin(subject)) {
            return false;
        }
        // 消费与调用参数指纹绑定的单次高危工具审批放行凭证（审批单通过后 15 分钟内允许原申请人以完全一致参数重试一次）
        if (consumeApprovalGrant(subject, descriptor.name(), args)) {
            return false;
        }
        return true;
    }

    @Override
    public String submitApprovalTicket(McpToolDescriptor descriptor,
                                       AuthSubject subject,
                                       Map<String, Object> args) {
        String toolName = descriptor == null || descriptor.name() == null ? "unknown" : descriptor.name();
        String riskLevel = descriptor == null || descriptor.riskLevel() == null ? "HIGH" : descriptor.riskLevel();
        String source = descriptor == null || descriptor.source() == null ? "LOCAL" : descriptor.source();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("toolName", toolName);
        payload.put("riskLevel", riskLevel);
        payload.put("source", source);
        payload.put("requiredPermission", descriptor == null ? "" : descriptor.requiredPermission());
        payload.put("applicantTenantId", resolveSubjectTenantId(subject));
        payload.put("applicantUsername", subject == null || subject.username() == null
                ? "anonymous" : subject.username());
        payload.put("arguments", args == null ? Collections.emptyMap() : args);

        String payloadJson = serializeSafely(payload);
        StartApprovalCommand command = new StartApprovalCommand(
                ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE,
                "高危 AI 工具调用审批: " + toolName,
                ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE,
                payloadJson,
                List.of()
        );
        WfInstanceView instance = workflowService.startInstance(subject, command);
        log.info("Spawned HITL workflow instance [{}] for high-risk MCP tool [{}] requested by [{}]",
                instance.instanceNo(), toolName, subject == null ? "anonymous" : subject.username());
        return instance.instanceNo();
    }

    /**
     * 监听高危 AI 工具 HITL 审批单办结事件（{@code APPROVED} / {@code REJECTED}）：
     * <ul>
     *   <li>当状态为 {@code APPROVED} 且业务载荷包含 {@code workflowRunId} 时，自动调用 {@link AgentWorkflowService}
     *       恢复挂起在 {@code HUMAN_APPROVAL} 节点的 Agent 工作流运行实例；</li>
     *   <li>写入真实准确的审批审计动作（{@code MCP_HITL_APPROVED} / {@code MCP_HITL_DENIED}）。</li>
     * </ul>
     *
     * @param event 审批办结领域事件
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onWorkflowApprovalCompleted(WorkflowApprovalCompletedEvent event) {
        if (event == null || (!ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE.equalsIgnoreCase(
                event.getBusinessType())
                && !ApprovalWorkflowService.AI_HITL_SOURCE_TYPE.equalsIgnoreCase(event.getBusinessType()))) {
            return;
        }
        if (event.getProcessCode() != null && !event.getProcessCode().isBlank()
                && !ApprovalWorkflowService.MCP_HIGH_RISK_PROCESS_CODE.equalsIgnoreCase(event.getProcessCode())) {
            log.warn("Ignored unexpected HITL event processCode [{}] for businessType [{}]",
                    event.getProcessCode(), event.getBusinessType());
            return;
        }
        boolean approved = ApprovalWorkflowService.STATUS_APPROVED.equalsIgnoreCase(event.getStatus());
        String workflowRunId = extractWorkflowRunId(event.getBusinessPayloadJson());
        String toolName = extractToolName(event.getBusinessPayloadJson());
        Long applicantTenantId = resolveEventApplicantTenantId(event);
        log.info("HITL MCP tool approval [{}] finished with status [{}], tenantId={}, workflowRunId={}, tool={}",
                event.getInstanceNo(), event.getStatus(), applicantTenantId, workflowRunId, toolName);

        String resumeNote = "";
        Map<String, Object> approvedArgs = extractArgumentsMap(event.getBusinessPayloadJson());
        // 在原申请人的租户上下文内校验其活跃状态，防止跨租户会话上下文下 findUserById 误判
        boolean applicantActive = !approved
                || Boolean.TRUE.equals(TenantContext.executeAsTenant(applicantTenantId, () -> isApplicantActive(event)));
        if (approved && !applicantActive) {
            log.warn("Skipped HITL grant and Agent resume for [{}] because applicantId={} is missing or disabled",
                    event.getInstanceNo(), event.getApplicantId());
            resumeNote = " [原申请人已停用或不存在，已中止签发授权与工作流恢复]";
        }
        if (approved && applicantActive && !toolName.isBlank() && event.getApplicantId() != null) {
            // 签发与已审批参数指纹绑定的 15 分钟单次放行凭证（既支持直接重试 MCP，也支持恢复后的 Agent 节点调用）
            issueApprovalGrant(applicantTenantId, event.getApplicantId(), toolName, approvedArgs, event.getInstanceNo());
            resumeNote = " [已签发一次性执行授权 tool=" + toolName + "]";
        }
        if (approved && applicantActive && !workflowRunId.isBlank() && agentWorkflowServiceProvider != null) {
            AgentWorkflowService agentWorkflowService = agentWorkflowServiceProvider.getIfAvailable();
            if (agentWorkflowService != null) {
                try {
                    // 使用 executeAsTenant 严格保存并恢复原租户上下文（含 ignore-tenant 标记），绝不污染调用方状态
                    String appendNote = TenantContext.executeAsTenant(applicantTenantId, () -> {
                        AuthSubject applicantSubject = buildOriginalApplicantSubject(event, applicantTenantId);
                        if (applicantSubject == null) {
                            log.warn("Skipped resuming Agent run [{}] for HITL [{}]: applicant subject unavailable",
                                    workflowRunId, event.getInstanceNo());
                            return " [原申请人账号不可用，未恢复 AgentRun=" + workflowRunId + "]";
                        }
                        Map<String, Object> patch = new LinkedHashMap<>();
                        patch.put("hitlInstanceNo", event.getInstanceNo());
                        patch.put("hitlStatus", event.getStatus());
                        agentWorkflowService.resumeRunAfterExternalApproval(
                                applicantSubject,
                                workflowRunId,
                                new AgentWorkflowService.ResumeWorkflowRunCommand(
                                        true,
                                        "审批单 " + event.getInstanceNo() + " 已通过，自动恢复暂停的 Agent 工作流",
                                        null,
                                        patch
                                )
                        );
                        return " [已恢复 AgentRun=" + workflowRunId + "]";
                    });
                    resumeNote += appendNote;
                } catch (Exception ex) {
                    log.warn("Auto-resuming paused Agent workflow run [{}] for HITL [{}] failed: {}",
                            workflowRunId, event.getInstanceNo(), ex.getMessage());
                    resumeNote += " [恢复 AgentRun=" + workflowRunId + " 失败: " + ex.getMessage() + "]";
                }
            }
        }

        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory != null) {
            try {
                directory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                        applicantTenantId,
                        event.getApplicantId() == null ? 0L : event.getApplicantId(),
                        "workflow-hitl",
                        "WORKFLOW_HITL",
                        approved ? "MCP_HITL_APPROVED" : "MCP_HITL_DENIED",
                        "EVENT",
                        "/api/v1/plugins/workflow/instances/" + event.getInstanceNo(),
                        "internal",
                        approved,
                        "HITL 审批单 " + event.getInstanceNo() + " 办结(" + event.getStatus() + ")" + resumeNote + ": "
                                + event.getBusinessPayloadJson()
                ));
            } catch (Exception ex) {
                log.warn("Recording HITL operation audit failed for [{}]: {}", event.getInstanceNo(), ex.getMessage());
            }
        }
    }

    private boolean isPlatformSuperAdmin(AuthSubject subject) {
        return subject != null
                && Long.valueOf(0L).equals(subject.tenantId())
                && subject.roles() != null
                && subject.roles().contains("SUPER_ADMIN");
    }

    private boolean isApplicantActive(WorkflowApprovalCompletedEvent event) {
        Long applicantId = event == null ? null : event.getApplicantId();
        if (applicantId == null || applicantId <= 0L) {
            return true;
        }
        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            return true;
        }
        return directory.findUserById(applicantId)
                .map(IdentityDirectorySeam.UserCredential::active)
                .orElse(false);
    }

    private AuthSubject buildOriginalApplicantSubject(WorkflowApprovalCompletedEvent event, Long applicantTenantId) {
        Long applicantId = event.getApplicantId() == null ? 0L : event.getApplicantId();
        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory != null && applicantId > 0L) {
            Optional<IdentityDirectorySeam.UserCredential> credCheck = directory.findUserById(applicantId);
            if (credCheck.isEmpty() || !credCheck.get().active()) {
                return null;
            }
            if (applicantTenantId != null && credCheck.get().tenantId() != null
                    && !Objects.equals(applicantTenantId, credCheck.get().tenantId())) {
                log.warn("Blocked HITL resume because applicant [{}] belongs to tenant [{}] instead of [{}]",
                        applicantId, credCheck.get().tenantId(), applicantTenantId);
                return null;
            }
            // 优先通过目录缝隙加载原申请人完整的实时角色、权限与部门范围（兼容下游 RAG/MCP 细粒度权限）
            Optional<AuthSubject> fullSubjectOpt = directory.loadSubjectByUserId(applicantId);
            if (fullSubjectOpt.isPresent()) {
                AuthSubject loaded = fullSubjectOpt.get();
                if (applicantTenantId != null && loaded.tenantId() != null
                        && !Objects.equals(applicantTenantId, loaded.tenantId())) {
                    log.warn("Blocked HITL resume because loaded AuthSubject [{}] tenant [{}] mismatched [{}]",
                            applicantId, loaded.tenantId(), applicantTenantId);
                    return null;
                }
                return loaded;
            }
        }
        String username = "applicant-" + applicantId;
        String displayName = "原申请人#" + applicantId;
        Long departmentId = 0L;
        if (directory != null && applicantId > 0L) {
            Optional<IdentityDirectorySeam.UserCredential> credOpt = directory.findUserById(applicantId);
            if (credOpt.isPresent()) {
                IdentityDirectorySeam.UserCredential cred = credOpt.get();
                if (cred.username() != null && !cred.username().isBlank()) {
                    username = cred.username().trim();
                }
                if (cred.displayName() != null && !cred.displayName().isBlank()) {
                    displayName = cred.displayName().trim();
                }
                if (cred.departmentId() != null) {
                    departmentId = cred.departmentId();
                }
            }
        }
        return new AuthSubject(
                applicantId,
                username,
                displayName,
                applicantTenantId,
                departmentId,
                departmentId > 0L ? Set.of(departmentId) : Set.of(),
                List.of(),
                List.of("ai:workflow:read", "ai:mcp:use"),
                DataScopeLevel.SELF_ONLY,
                "WORKFLOW_HITL"
        );
    }

    private void issueApprovalGrant(Long tenantId,
                                    Long applicantId,
                                    String toolName,
                                    Map<String, Object> args,
                                    String instanceNo) {
        String key = buildGrantKey(tenantId, applicantId, toolName, args);
        MultiLevelCacheService cache = cacheServiceProvider == null ? null : cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            cache.put(key, instanceNo == null ? "APPROVED" : instanceNo, APPROVAL_GRANT_TTL);
        } else {
            localApprovalGrants.put(key, Instant.now().plus(APPROVAL_GRANT_TTL));
        }
        log.info("Issued single-use MCP high-risk approval grant key={} instanceNo={} ttl=15m", key, instanceNo);
    }

    private boolean consumeApprovalGrant(AuthSubject subject, String toolName, Map<String, Object> args) {
        if (subject == null || subject.userId() == null || toolName == null || toolName.isBlank()) {
            return false;
        }
        String key = buildGrantKey(resolveSubjectTenantId(subject), subject.userId(), toolName, args);
        MultiLevelCacheService cache = cacheServiceProvider == null ? null : cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            // 原子读取并删除一次性票据，彻底封堵并发双发 TOCTOU 重复执行高危 MCP 工具
            Optional<String> grant = cache.getAndDelete(key, String.class);
            if (grant.isPresent()) {
                log.info("Consumed single-use MCP high-risk approval grant key={} instanceNo={}", key, grant.get());
                return true;
            }
            return false;
        }
        Instant expiry = localApprovalGrants.remove(key);
        return expiry != null && Instant.now().isBefore(expiry);
    }

    private String buildGrantKey(Long tenantId, Long userId, String toolName, Map<String, Object> args) {
        long safeTenant = tenantId == null ? 0L : tenantId;
        String argsHash = computeArgumentsFingerprint(args);
        return APPROVAL_GRANT_PREFIX + safeTenant + ":" + userId + ":" + toolName.trim() + ":" + argsHash;
    }

    private String computeArgumentsFingerprint(Map<String, Object> args) {
        Object canonical = canonicalizeForHash(args == null ? Collections.emptyMap() : args);
        String json;
        try {
            json = objectMapper.writeValueAsString(canonical);
        } catch (Exception ex) {
            json = String.valueOf(canonical);
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(json.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private Object canonicalizeForHash(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(String.valueOf(entry.getKey()), canonicalizeForHash(entry.getValue()));
            }
            return sorted;
        }
        if (value instanceof List<?> list) {
            List<Object> normalized = new ArrayList<>(list.size());
            for (Object item : list) {
                normalized.add(canonicalizeForHash(item));
            }
            return normalized;
        }
        if (value instanceof Number num) {
            // 统一整数语义（如 Integer 1 与 Long 1），避免 JSON 反序列化类型差异导致合法重试不命中指纹
            double d = num.doubleValue();
            if (Double.isFinite(d) && d == Math.rint(d)
                    && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                return num.longValue();
            }
            return num;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractArgumentsMap(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            JsonNode argsNode = root.path("arguments");
            if (argsNode != null && argsNode.isObject()) {
                Map<String, Object> parsed = objectMapper.convertValue(argsNode, Map.class);
                return parsed == null ? Collections.emptyMap() : parsed;
            }
        } catch (Exception ignored) {
            // Fall back to empty map
        }
        return Collections.emptyMap();
    }

    private Long resolveSubjectTenantId(AuthSubject subject) {
        if (subject != null && subject.tenantId() != null) {
            return subject.tenantId();
        }
        Long explicit = TenantContext.getExplicitTenantId();
        return explicit != null ? explicit : 0L;
    }

    private Long resolveEventApplicantTenantId(WorkflowApprovalCompletedEvent event) {
        if (event.getTenantId() != null) {
            return event.getTenantId();
        }
        String payloadJson = event.getBusinessPayloadJson();
        if (payloadJson != null && !payloadJson.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(payloadJson);
                if (root.has("applicantTenantId") && root.get("applicantTenantId").isNumber()) {
                    return root.get("applicantTenantId").asLong();
                }
            } catch (Exception ignored) {
                // Fall back to current tenant context
            }
        }
        return TenantContext.getTenantId();
    }

    private String extractToolName(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            String top = root.path("toolName").asString("");
            if (!top.isBlank()) {
                return top.trim();
            }
            return root.path("toolCode").asString("").trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private String extractWorkflowRunId(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return "";
        }
        try {
            JsonNode root = objectMapper.readTree(payloadJson);
            String top = root.path("workflowRunId").asString("");
            if (!top.isBlank()) {
                return top.trim();
            }
            String nested = root.path("arguments").path("workflowRunId").asString("");
            return nested.trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private String serializeSafely(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            return "{\"error\":\"payload_serialization_failed\"}";
        }
    }
}
