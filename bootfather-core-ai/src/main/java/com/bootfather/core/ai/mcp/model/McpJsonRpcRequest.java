package com.bootfather.core.ai.mcp.model;

import java.util.Map;

/**
 * 标准 JSON-RPC 2.0 MCP 请求契约（供 {@code /api/v1/mcp/rpc} 入站服务端与远端客户端共用）。
 *
 * @param jsonrpc 协议版本号（默认 {@code 2.0}）
 * @param id      请求关联 ID（支持字符串或数字）
 * @param method  MCP 方法名（{@code initialize} / {@code tools/list} / {@code tools/call}）
 * @param params  方法入参对象
 */
public record McpJsonRpcRequest(
        String jsonrpc,
        Object id,
        String method,
        Map<String, Object> params
) {
}
