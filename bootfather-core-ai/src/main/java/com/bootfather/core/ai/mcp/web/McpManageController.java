package com.bootfather.core.ai.mcp.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.ai.mcp.model.McpAgentRunRequest;
import com.bootfather.core.ai.mcp.model.McpAgentRunResponse;
import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.ai.mcp.model.McpToolInvokeResult;
import com.bootfather.core.ai.mcp.model.McpToolView;
import com.bootfather.core.ai.mcp.service.McpService;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * 双向受控 MCP 工具中心与外部 MCP Server 管理 REST 控制器。
 */
@Tag(name = "AI MCP Management", description = "本地 MCP 工具目录与试调、外部 MCP Server 注册治理与步数熔断 Agent 试跑")
@RestController
@RequestMapping("/api/v1/ai/mcp")
public class McpManageController {

    private final McpService mcpService;

    public McpManageController(McpService mcpService) {
        this.mcpService = mcpService;
    }

    @Operation(summary = "查询全部本地 MCP 工具目录（含当前账号授权状态）")
    @SaCheckPermission("ai:mcp:use")
    @GetMapping("/tools")
    public ApiResponse<List<McpToolView>> listLocalTools() {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(mcpService.listLocalTools(subject));
    }

    @Operation(summary = "受控试调指定本地 MCP 工具（校验工具级 RBAC 权限并落库审计）")
    @SaCheckPermission("ai:mcp:use")
    @PostMapping("/tools/{toolName}/invoke")
    public ApiResponse<McpToolInvokeResult> invokeLocalTool(
            @PathVariable String toolName,
            @RequestBody(required = false) InvokeLocalToolPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        Map<String, Object> args = payload == null ? Map.of() : payload.arguments();
        return ApiResponse.ok(mcpService.invokeLocalTool(subject, toolName, args));
    }

    @Operation(summary = "查询已注册的外部 MCP Server 列表")
    @SaCheckPermission("ai:mcp:use")
    @GetMapping("/servers")
    public ApiResponse<List<McpService.AiMcpServerView>> listServers() {
        return ApiResponse.ok(mcpService.listServers());
    }

    @Operation(summary = "注册新的外部 MCP Server（认证头 SM4 密文存储）")
    @SaCheckPermission("ai:mcp:manage")
    @PostMapping("/servers")
    public ApiResponse<McpService.AiMcpServerView> createServer(@Valid @RequestBody CreateServerPayload payload) {
        McpService.SaveMcpServerCommand cmd = new McpService.SaveMcpServerCommand(
                payload.serverCode(),
                payload.serverName(),
                payload.endpointUrl(),
                payload.transportType(),
                payload.authHeader(),
                payload.enabled(),
                payload.timeoutSeconds(),
                payload.maxSteps(),
                payload.remark()
        );
        return ApiResponse.ok(mcpService.createServer(cmd));
    }

    @Operation(summary = "更新外部 MCP Server 配置")
    @SaCheckPermission("ai:mcp:manage")
    @PutMapping("/servers/{id}")
    public ApiResponse<McpService.AiMcpServerView> updateServer(
            @PathVariable Long id,
            @RequestBody UpdateServerPayload payload) {
        McpService.SaveMcpServerCommand cmd = new McpService.SaveMcpServerCommand(
                null,
                payload.serverName(),
                payload.endpointUrl(),
                payload.transportType(),
                payload.authHeader(),
                payload.enabled(),
                payload.timeoutSeconds(),
                payload.maxSteps(),
                payload.remark()
        );
        return ApiResponse.ok(mcpService.updateServer(id, cmd));
    }

    @Operation(summary = "逻辑删除外部 MCP Server")
    @SaCheckPermission("ai:mcp:manage")
    @DeleteMapping("/servers/{id}")
    public ApiResponse<Void> deleteServer(@PathVariable Long id) {
        mcpService.deleteServer(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "发现指定外部 MCP Server 暴露的远端工具清单")
    @SaCheckPermission("ai:mcp:use")
    @GetMapping("/servers/{id}/tools")
    public ApiResponse<List<McpToolDescriptor>> discoverRemoteTools(@PathVariable Long id) {
        return ApiResponse.ok(mcpService.discoverRemoteTools(id));
    }

    @Operation(summary = "受控调用指定外部 MCP Server 的远端工具并落库审计")
    @SaCheckPermission("ai:mcp:use")
    @PostMapping("/servers/{id}/invoke")
    public ApiResponse<McpToolInvokeResult> invokeRemoteTool(
            @PathVariable Long id,
            @Valid @RequestBody InvokeRemoteToolPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(mcpService.invokeRemoteTool(subject, id, payload.toolName(), payload.arguments()));
    }

    @Operation(summary = "运行受控 MCP Agent 多步决策循环（含最大步数熔断 AI0201 与逐跳 RBAC 防护）")
    @SaCheckPermission("ai:mcp:use")
    @PostMapping("/agent-run")
    public ApiResponse<McpAgentRunResponse> runControlledAgent(@Valid @RequestBody AgentRunPayload payload) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        McpAgentRunRequest request = new McpAgentRunRequest(
                payload.prompt(),
                payload.providerCode(),
                payload.modelName(),
                payload.maxSteps(),
                payload.allowedTools()
        );
        return ApiResponse.ok(mcpService.runControlledAgentLoop(subject, request));
    }

    public record InvokeLocalToolPayload(Map<String, Object> arguments) {
    }

    public record CreateServerPayload(
            @NotBlank(message = "serverCode 不能为空") String serverCode,
            @NotBlank(message = "serverName 不能为空") String serverName,
            @NotBlank(message = "endpointUrl 不能为空") String endpointUrl,
            String transportType,
            String authHeader,
            Boolean enabled,
            Integer timeoutSeconds,
            Integer maxSteps,
            String remark
    ) {
    }

    public record UpdateServerPayload(
            String serverName,
            String endpointUrl,
            String transportType,
            String authHeader,
            Boolean enabled,
            Integer timeoutSeconds,
            Integer maxSteps,
            String remark
    ) {
    }

    public record InvokeRemoteToolPayload(
            @NotBlank(message = "toolName 不能为空") String toolName,
            Map<String, Object> arguments
    ) {
    }

    public record AgentRunPayload(
            @NotBlank(message = "prompt 不能为空") String prompt,
            String providerCode,
            String modelName,
            Integer maxSteps,
            List<String> allowedTools
    ) {
    }
}
