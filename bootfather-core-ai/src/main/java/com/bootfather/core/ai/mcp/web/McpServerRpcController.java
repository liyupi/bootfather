package com.bootfather.core.ai.mcp.web;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.bootfather.core.ai.mcp.model.McpJsonRpcRequest;
import com.bootfather.core.ai.mcp.model.McpJsonRpcResponse;
import com.bootfather.core.ai.mcp.service.McpService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 鉴权受控 JSON-RPC 2.0 入站 MCP Server 端点（默认强制 Sa-Token 登录态与逐工具 RBAC 权限拦截）。
 */
@Tag(name = "AI MCP Server RPC", description = "标准 JSON-RPC 2.0 鉴权受控 MCP Server 协议入口")
@RestController
@RequestMapping("/api/v1/mcp")
public class McpServerRpcController {

    private final McpService mcpService;

    public McpServerRpcController(McpService mcpService) {
        this.mcpService = mcpService;
    }

    /**
     * 处理 JSON-RPC 2.0 MCP 协议调用（{@code initialize} / {@code tools/list} / {@code tools/call}）。
     *
     * @param request JSON-RPC 2.0 请求体
     * @return 标准 JSON-RPC 2.0 响应体
     */
    @Operation(summary = "MCP JSON-RPC 2.0 协议端点", description = "要求登录鉴权，并在 tools/call 时强制校验目标工具权限码与落库审计")
    @SaCheckLogin
    @PostMapping("/rpc")
    public McpJsonRpcResponse rpc(@RequestBody McpJsonRpcRequest request) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return mcpService.handleJsonRpc(subject, request);
    }
}
