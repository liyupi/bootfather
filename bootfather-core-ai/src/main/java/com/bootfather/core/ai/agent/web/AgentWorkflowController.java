package com.bootfather.core.ai.agent.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.ai.agent.model.AgentGraphNode;
import com.bootfather.core.ai.agent.service.AgentWorkflowService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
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
 * Agent 状态图工作流编排、运行实例追踪与 Checkpoint 断点恢复 REST 控制器。
 */
@Tag(name = "AI Agent Workflows", description = "Spring AI Alibaba Graph 工作流定义、人工审批暂停与 Checkpoint 恢复")
@RestController
@RequestMapping("/api/v1/ai/workflows")
public class AgentWorkflowController {

    private final AgentWorkflowService workflowService;

    public AgentWorkflowController(AgentWorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @Operation(summary = "查询当前租户全部 Agent 工作流定义")
    @SaCheckPermission("ai:workflow:read")
    @GetMapping
    public ApiResponse<List<AgentWorkflowService.WorkflowDefView>> listWorkflows() {
        return ApiResponse.ok(workflowService.listWorkflows());
    }

    @Operation(summary = "新建 Agent 工作流定义")
    @SaCheckPermission("ai:workflow:write")
    @PostMapping
    public ApiResponse<AgentWorkflowService.WorkflowDefView> createWorkflow(
            @Valid @RequestBody CreateWorkflowPayload payload) {
        AgentWorkflowService.SaveWorkflowCommand cmd = new AgentWorkflowService.SaveWorkflowCommand(
                payload.workflowCode(),
                payload.workflowName(),
                payload.description(),
                payload.nodes(),
                payload.nodesJson(),
                payload.maxSteps(),
                payload.defaultProviderCode(),
                payload.status()
        );
        return ApiResponse.ok(workflowService.createWorkflow(cmd));
    }

    @Operation(summary = "更新指定 Agent 工作流定义")
    @SaCheckPermission("ai:workflow:write")
    @PutMapping("/{id}")
    public ApiResponse<AgentWorkflowService.WorkflowDefView> updateWorkflow(
            @PathVariable Long id,
            @RequestBody UpdateWorkflowPayload payload) {
        AgentWorkflowService.SaveWorkflowCommand cmd = new AgentWorkflowService.SaveWorkflowCommand(
                null,
                payload.workflowName(),
                payload.description(),
                payload.nodes(),
                payload.nodesJson(),
                payload.maxSteps(),
                payload.defaultProviderCode(),
                payload.status()
        );
        return ApiResponse.ok(workflowService.updateWorkflow(id, cmd));
    }

    @Operation(summary = "逻辑删除指定 Agent 工作流定义")
    @SaCheckPermission("ai:workflow:write")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteWorkflow(@PathVariable Long id) {
        workflowService.deleteWorkflow(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "启动一次新的 Agent 工作流运行实例")
    @SaCheckPermission("ai:workflow:read")
    @PostMapping("/{id}/runs")
    public ApiResponse<AgentWorkflowService.WorkflowRunView> startRun(
            @PathVariable Long id,
            @RequestBody(required = false) StartRunPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        String prompt = resolvePrompt(payload);
        AgentWorkflowService.StartWorkflowRunCommand cmd = new AgentWorkflowService.StartWorkflowRunCommand(
                prompt,
                payload == null ? null : payload.providerCode(),
                payload == null ? null : payload.modelName(),
                payload == null ? null : payload.autoApprove(),
                payload == null ? null : payload.interruptAtNode(),
                payload == null ? null : payload.initialContext()
        );
        return ApiResponse.ok(workflowService.startRun(subject, id, cmd));
    }

    @Operation(summary = "查询 Agent 工作流运行实例列表")
    @SaCheckPermission("ai:workflow:read")
    @GetMapping("/runs")
    public ApiResponse<List<AgentWorkflowService.WorkflowRunView>> listRuns(
            @RequestParam(value = "workflowId", required = false) Long workflowId) {
        return ApiResponse.ok(workflowService.listRuns(AuthContextHelper.requireSubject(), workflowId));
    }

    @Operation(summary = "查询单个工作流运行实例详情及 Checkpoint 时间线")
    @SaCheckPermission("ai:workflow:read")
    @GetMapping("/runs/{runId}")
    public ApiResponse<AgentWorkflowService.WorkflowRunView> getRun(@PathVariable String runId) {
        return ApiResponse.ok(workflowService.getRun(AuthContextHelper.requireSubject(), runId));
    }

    @Operation(summary = "查询指定运行实例的全部持久化 Checkpoint 列表")
    @SaCheckPermission("ai:workflow:read")
    @GetMapping("/runs/{runId}/checkpoints")
    public ApiResponse<List<AgentWorkflowService.WorkflowCheckpointView>> listCheckpoints(@PathVariable String runId) {
        return ApiResponse.ok(workflowService.listCheckpoints(AuthContextHelper.requireSubject(), runId));
    }

    @Operation(summary = "从持久化 Checkpoint 恢复暂停中的工作流运行（不重复执行已完成节点）")
    @SaCheckPermission("ai:workflow:read")
    @PostMapping("/runs/{runId}/resume")
    public ApiResponse<AgentWorkflowService.WorkflowRunView> resumeRun(
            @PathVariable String runId,
            @RequestBody(required = false) ResumeRunPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        AgentWorkflowService.ResumeWorkflowRunCommand cmd = payload == null
                ? new AgentWorkflowService.ResumeWorkflowRunCommand(true, "", "", null)
                : new AgentWorkflowService.ResumeWorkflowRunCommand(
                        payload.approved(),
                        payload.approvalComment(),
                        payload.additionalInput(),
                        payload.statePatch()
                );
        return ApiResponse.ok(workflowService.resumeRun(subject, runId, cmd));
    }

    private String resolvePrompt(StartRunPayload payload) {
        if (payload == null) {
            return null;
        }
        if (payload.inputPrompt() != null && !payload.inputPrompt().isBlank()) {
            return payload.inputPrompt();
        }
        if (payload.input() != null && !payload.input().isBlank()) {
            return payload.input();
        }
        return payload.prompt();
    }

    public record CreateWorkflowPayload(
            @NotBlank(message = "workflowCode 不能为空") String workflowCode,
            @NotBlank(message = "workflowName 不能为空") String workflowName,
            String description,
            List<AgentGraphNode> nodes,
            String nodesJson,
            Integer maxSteps,
            String defaultProviderCode,
            String status
    ) {
    }

    public record UpdateWorkflowPayload(
            String workflowName,
            String description,
            List<AgentGraphNode> nodes,
            String nodesJson,
            Integer maxSteps,
            String defaultProviderCode,
            String status
    ) {
    }

    public record StartRunPayload(
            String inputPrompt,
            String input,
            String prompt,
            String providerCode,
            String modelName,
            Boolean autoApprove,
            String interruptAtNode,
            Map<String, Object> initialContext
    ) {
    }

    public record ResumeRunPayload(
            Boolean approved,
            String approvalComment,
            String additionalInput,
            Map<String, Object> statePatch
    ) {
    }
}
