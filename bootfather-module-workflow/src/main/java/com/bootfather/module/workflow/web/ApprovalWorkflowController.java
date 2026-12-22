package com.bootfather.module.workflow.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.module.workflow.model.SaveProcessDefCommand;
import com.bootfather.module.workflow.model.StartApprovalCommand;
import com.bootfather.module.workflow.model.WfInstanceView;
import com.bootfather.module.workflow.model.WfProcessDefView;
import com.bootfather.module.workflow.model.WfTaskView;
import com.bootfather.module.workflow.service.ApprovalWorkflowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 轻量级审批流插件 REST 控制器（严格分层：仅依赖 {@link ApprovalWorkflowService}，绝不触碰 Mapper）。
 */
@Tag(name = "Plugin - Approval Workflow", description = "轻量级审批流（或签/会签/转办/退回）与高危 AI 工具人工审批中心")
@RestController
@RequestMapping("/api/v1/plugins/workflow")
@ConditionalOnProperty(prefix = "bootfather.plugins.workflow", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ApprovalWorkflowController {

    private final ApprovalWorkflowService workflowService;

    public ApprovalWorkflowController(ApprovalWorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @Operation(summary = "查询全部审批流程模板定义")
    @SaCheckPermission("plugin:workflow:read")
    @GetMapping("/definitions")
    public ApiResponse<List<WfProcessDefView>> listDefinitions() {
        return ApiResponse.ok(workflowService.listDefinitions());
    }

    @Operation(summary = "新增审批流程模板定义")
    @SaCheckPermission("plugin:workflow:write")
    @PostMapping("/definitions")
    public ApiResponse<WfProcessDefView> createDefinition(@Valid @RequestBody CreateProcessDefPayload payload) {
        String resolvedStatus = resolveStatus(payload.status(), payload.enabled());
        List<Long> resolvedApprovers = resolveFallbackApprovers(
                payload.approverUserIds(), payload.approverUserIdsJson(), payload.nodesJson());
        SaveProcessDefCommand cmd = new SaveProcessDefCommand(
                payload.processCode(),
                payload.processName(),
                payload.approvalMode(),
                resolvedApprovers,
                payload.approverUserIdsJson(),
                payload.nodesJson(),
                payload.description(),
                resolvedStatus,
                payload.category()
        );
        return ApiResponse.ok(workflowService.createDefinition(cmd));
    }

    @Operation(summary = "更新审批流程模板定义")
    @SaCheckPermission("plugin:workflow:write")
    @PutMapping("/definitions/{id}")
    public ApiResponse<WfProcessDefView> updateDefinition(
            @PathVariable Long id,
            @RequestBody UpdateProcessDefPayload payload) {
        String resolvedStatus = resolveStatus(payload.status(), payload.enabled());
        SaveProcessDefCommand cmd = new SaveProcessDefCommand(
                null,
                payload.processName(),
                payload.approvalMode(),
                payload.approverUserIds(),
                payload.approverUserIdsJson(),
                payload.nodesJson(),
                payload.description(),
                resolvedStatus,
                payload.category()
        );
        return ApiResponse.ok(workflowService.updateDefinition(id, cmd));
    }

    @Operation(summary = "删除审批流程模板定义")
    @SaCheckPermission("plugin:workflow:write")
    @DeleteMapping("/definitions/{id}")
    public ApiResponse<Void> deleteDefinition(@PathVariable Long id) {
        workflowService.deleteDefinition(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "查询审批实例列表（含任务明细，支持按状态、业务类型与仅我发起过滤）")
    @SaCheckPermission("plugin:workflow:read")
    @GetMapping("/instances")
    public ApiResponse<List<WfInstanceView>> listInstances(
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "businessType", required = false) String businessType,
            @RequestParam(name = "mineOnly", required = false, defaultValue = "false") Boolean mineOnly) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(workflowService.listInstances(status, businessType, mineOnly, subject));
    }

    @Operation(summary = "查询我的个人审批待办或已办任务列表")
    @SaCheckPermission("plugin:workflow:read")
    @GetMapping("/tasks/my")
    public ApiResponse<List<WfTaskView>> listMyTasks(
            @RequestParam(name = "scope", required = false, defaultValue = "PENDING") String scope) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(workflowService.listMyTasks(subject, scope));
    }

    @Operation(summary = "发起人撤回尚未办结的审批流程实例")
    @SaCheckPermission("plugin:workflow:read")
    @PostMapping("/instances/{id}/withdraw")
    public ApiResponse<WfInstanceView> withdrawInstance(
            @PathVariable Long id,
            @RequestBody(required = false) TaskDecisionPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String comment = payload == null ? null : payload.comment();
        return ApiResponse.ok(workflowService.withdrawInstance(subject, id, comment));
    }

    @Operation(summary = "发起新的审批流程实例")
    @SaCheckPermission("plugin:workflow:read")
    @PostMapping("/instances")
    public ApiResponse<WfInstanceView> startInstance(@Valid @RequestBody StartInstancePayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String businessType = (payload.businessType() != null && !payload.businessType().isBlank())
                ? payload.businessType().trim() : (payload.sourceType() == null ? null : payload.sourceType().trim());
        // 安全红线：严禁外部 REST 伪造系统内部 HITL 业务类型，防止自批绕过高危 MCP 工具与 Agent 审批闸门
        if (ApprovalWorkflowService.MCP_HIGH_RISK_BUSINESS_TYPE.equalsIgnoreCase(businessType)
                || ApprovalWorkflowService.AI_HITL_SOURCE_TYPE.equalsIgnoreCase(businessType)) {
            throw new com.bootfather.core.framework.exception.BootFatherException(
                    com.bootfather.core.framework.api.StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止通过外部接口伪造系统保留审批类型: " + businessType);
        }
        // 安全红线：严禁外部 REST 覆盖流程定义审批人（overrideApproverIds 仅保留给服务端内部编排调用）
        if (payload.overrideApproverIds() != null && !payload.overrideApproverIds().isEmpty()) {
            throw new com.bootfather.core.framework.exception.BootFatherException(
                    com.bootfather.core.framework.api.StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止通过外部接口覆盖流程预设审批人");
        }
        String businessPayloadJson = (payload.businessPayloadJson() != null && !payload.businessPayloadJson().isBlank())
                ? payload.businessPayloadJson() : payload.payloadJson();
        StartApprovalCommand cmd = new StartApprovalCommand(
                payload.processCode(),
                payload.title(),
                businessType,
                businessPayloadJson,
                List.of()
        );
        return ApiResponse.ok(workflowService.startInstance(subject, cmd));
    }

    @Operation(summary = "查询指定审批实例下的任务明细列表")
    @SaCheckPermission("plugin:workflow:read")
    @GetMapping("/instances/{id}/tasks")
    public ApiResponse<List<WfTaskView>> listInstanceTasks(@PathVariable Long id) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(workflowService.listTasksByInstance(id, subject));
    }

    @Operation(summary = "审批通过指定待办任务（支持或签自动闭环与会签全员校验）")
    @SaCheckPermission("plugin:workflow:read")
    @PostMapping("/tasks/{taskId}/approve")
    public ApiResponse<WfInstanceView> approveTask(
            @PathVariable Long taskId,
            @RequestBody(required = false) TaskDecisionPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String comment = payload == null ? null : payload.comment();
        return ApiResponse.ok(workflowService.approveTask(subject, taskId, comment));
    }

    @Operation(summary = "驳回指定待办任务并终止审批实例")
    @SaCheckPermission("plugin:workflow:read")
    @PostMapping("/tasks/{taskId}/reject")
    public ApiResponse<WfInstanceView> rejectTask(
            @PathVariable Long taskId,
            @RequestBody(required = false) TaskDecisionPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String comment = payload == null ? null : payload.comment();
        return ApiResponse.ok(workflowService.rejectTask(subject, taskId, comment));
    }

    @Operation(summary = "将待办任务转办给指定新审批人")
    @SaCheckPermission("plugin:workflow:read")
    @PostMapping("/tasks/{taskId}/transfer")
    public ApiResponse<WfInstanceView> transferTask(
            @PathVariable Long taskId,
            @RequestBody TransferTaskPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        Long targetId = resolveTargetUserId(payload);
        String targetName = resolveTargetUserName(payload);
        return ApiResponse.ok(workflowService.transferTask(
                subject, taskId, targetId, targetName, payload == null ? null : payload.comment()));
    }

    @Operation(summary = "退回指定待办任务至发起人")
    @SaCheckPermission("plugin:workflow:read")
    @PostMapping("/tasks/{taskId}/return")
    public ApiResponse<WfInstanceView> returnTask(
            @PathVariable Long taskId,
            @RequestBody(required = false) TaskDecisionPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String comment = payload == null ? null : payload.comment();
        return ApiResponse.ok(workflowService.returnTask(subject, taskId, comment));
    }

    private String resolveStatus(String explicitStatus, Boolean enabledFlag) {
        if (explicitStatus != null && !explicitStatus.isBlank()) {
            return explicitStatus;
        }
        if (enabledFlag != null) {
            return enabledFlag ? "ACTIVE" : "DISABLED";
        }
        return null;
    }

    private List<Long> resolveFallbackApprovers(List<Long> ids, String json, String nodesJson) {
        if ((ids != null && !ids.isEmpty())
                || (json != null && !json.isBlank())
                || (nodesJson != null && !nodesJson.isBlank())) {
            return ids;
        }
        return List.of(400L);
    }

    private Long resolveTargetUserId(TransferTaskPayload payload) {
        if (payload == null) {
            return null;
        }
        if (payload.targetUserId() != null) {
            return payload.targetUserId();
        }
        String raw = (payload.targetAssignee() != null && !payload.targetAssignee().isBlank())
                ? payload.targetAssignee().trim() : payload.transferTo();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException ignored) {
            return workflowService.resolveUserIdByUsername(trimmed);
        }
    }

    private String resolveTargetUserName(TransferTaskPayload payload) {
        if (payload == null) {
            return null;
        }
        if (payload.targetUserName() != null && !payload.targetUserName().isBlank()) {
            return payload.targetUserName();
        }
        if (payload.targetAssignee() != null && !payload.targetAssignee().isBlank()) {
            return payload.targetAssignee();
        }
        return payload.transferTo();
    }

    public record CreateProcessDefPayload(
            @NotBlank(message = "processCode 不能为空") String processCode,
            @NotBlank(message = "processName 不能为空") String processName,
            String category,
            String approvalMode,
            List<Long> approverUserIds,
            String approverUserIdsJson,
            String nodesJson,
            String description,
            String status,
            Boolean enabled
    ) {
    }

    public record UpdateProcessDefPayload(
            String processName,
            String category,
            String approvalMode,
            List<Long> approverUserIds,
            String approverUserIdsJson,
            String nodesJson,
            String description,
            String status,
            Boolean enabled
    ) {
    }

    public record StartInstancePayload(
            @NotBlank(message = "processCode 不能为空") String processCode,
            @NotBlank(message = "title 不能为空") String title,
            String businessType,
            String sourceType,
            String businessPayloadJson,
            String payloadJson,
            List<Long> overrideApproverIds
    ) {
    }

    public record TaskDecisionPayload(String comment) {
    }

    public record TransferTaskPayload(
            Long targetUserId,
            String targetUserName,
            String targetAssignee,
            String transferTo,
            String comment
    ) {
    }
}
