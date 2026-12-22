package com.bootfather.core.ai.mcp.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 标准 JSON-RPC 2.0 MCP 响应契约。
 *
 * @param jsonrpc 协议版本号（固定 {@code 2.0}）
 * @param id      对应的请求关联 ID
 * @param result  成功响应体（与 {@code error} 互斥）
 * @param error   失败错误体（与 {@code result} 互斥）
 */
public record McpJsonRpcResponse(
        String jsonrpc,
        Object id,
        Object result,
        Map<String, Object> error
) {
    public static McpJsonRpcResponse success(Object id, Object result) {
        return new McpJsonRpcResponse("2.0", id, result, null);
    }

    public static McpJsonRpcResponse error(Object id, int code, String message) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", code);
        err.put("message", message);
        return new McpJsonRpcResponse("2.0", id, null, err);
    }
}
