package com.bootfather.core.ai.mcp.client;

import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.security.SafeOutboundHttpFactory;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 受控外部 MCP Server JSON-RPC 2.0 客户端（基于 Spring {@link RestClient}）。
 *
 * <p>支持按目标服务端独立配置超时与 SM4 解密后的认证请求头，执行标准 {@code tools/list} 与
 * {@code tools/call} 协议交互。</p>
 */
@Component
public class McpRemoteClient {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;
    private final OutboundUrlGuard outboundUrlGuard;

    /**
     * 使用默认严格防 SSRF 守卫构造远端 MCP 客户端。
     *
     * @param objectMapper JSON 序列化器
     */
    public McpRemoteClient(ObjectMapper objectMapper) {
        this(objectMapper, OutboundUrlGuard.strictDefault());
    }

    /**
     * 由 Spring 容器注入统一 {@link OutboundUrlGuard} 构造远端 MCP 客户端。
     *
     * @param objectMapper             JSON 序列化器
     * @param outboundUrlGuardProvider 出站防 SSRF 守卫提供者
     */
    @Autowired
    public McpRemoteClient(ObjectMapper objectMapper, ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(objectMapper, outboundUrlGuardProvider == null
                ? OutboundUrlGuard.strictDefault()
                : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    /**
     * 显式注入 {@link OutboundUrlGuard} 构造远端 MCP 客户端（便于单测与 WireMock 回环放行）。
     *
     * @param objectMapper     JSON 序列化器
     * @param outboundUrlGuard 出站防 SSRF 守卫
     */
    public McpRemoteClient(ObjectMapper objectMapper, OutboundUrlGuard outboundUrlGuard) {
        this.objectMapper = objectMapper;
        this.outboundUrlGuard = outboundUrlGuard == null ? OutboundUrlGuard.strictDefault() : outboundUrlGuard;
    }

    /**
     * 向已注册的外部 MCP Server 发送 JSON-RPC 2.0 {@code tools/list} 发现远端工具目录。
     *
     * @param serverCode     外部服务编码
     * @param endpointUrl    远端端点 URL
     * @param authHeader     解密后的可选认证请求头（支持 {@code Header-Name: value} 或纯 Token）
     * @param timeoutSeconds 请求超时秒数
     * @return 远端 MCP 工具描述符列表
     */
    public List<McpToolDescriptor> listTools(String serverCode,
                                             String endpointUrl,
                                             String authHeader,
                                             int timeoutSeconds) {
        JsonNode resultNode = executeJsonRpc(endpointUrl, authHeader, timeoutSeconds, "tools/list", Map.of());
        JsonNode toolsNode = resultNode.path("tools");
        if (!toolsNode.isArray()) {
            return List.of();
        }
        List<McpToolDescriptor> descriptors = new ArrayList<>();
        String source = "REMOTE:" + serverCode;
        for (JsonNode item : toolsNode) {
            String name = item.path("name").asString("");
            if (name.isBlank()) {
                continue;
            }
            String description = item.path("description").asString("");
            Map<String, Object> inputSchema = Collections.emptyMap();
            JsonNode schemaNode = item.path("inputSchema");
            if (schemaNode != null && schemaNode.isObject()) {
                inputSchema = objectMapper.convertValue(schemaNode, MAP_TYPE);
            }
            descriptors.add(new McpToolDescriptor(
                    name,
                    description,
                    "ai:mcp:use",
                    "MEDIUM",
                    false,
                    source,
                    inputSchema
            ));
        }
        return descriptors;
    }

    /**
     * 向已注册的外部 MCP Server 发送 JSON-RPC 2.0 {@code tools/call} 调用指定远端工具。
     *
     * @param endpointUrl    远端端点 URL
     * @param authHeader     解密后的可选认证请求头
     * @param timeoutSeconds 请求超时秒数
     * @param toolName       远端工具名
     * @param arguments      调用入参
     * @return 远端返回的 {@code result} 对象
     */
    public Object callTool(String endpointUrl,
                           String authHeader,
                           int timeoutSeconds,
                           String toolName,
                           Map<String, Object> arguments) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", toolName);
        params.put("arguments", arguments == null ? Map.of() : arguments);
        JsonNode resultNode = executeJsonRpc(endpointUrl, authHeader, timeoutSeconds, "tools/call", params);
        return objectMapper.convertValue(resultNode, Object.class);
    }

    private JsonNode executeJsonRpc(String endpointUrl,
                                    String authHeader,
                                    int timeoutSeconds,
                                    String method,
                                    Map<String, Object> params) {
        if (endpointUrl == null || endpointUrl.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "外部 MCP Server endpointUrl 不能为空");
        }
        URI validatedUri = outboundUrlGuard.validateAndParse(endpointUrl, "外部 MCP Server");
        int safeTimeout = Math.min(180, Math.max(2, timeoutSeconds));
        RestClient client = RestClient.builder()
                .requestFactory(SafeOutboundHttpFactory.createRequestFactory(
                        outboundUrlGuard, "外部 MCP Server", Duration.ofSeconds(safeTimeout)))
                .build();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jsonrpc", "2.0");
        payload.put("id", "bf-mcp-" + UUID.randomUUID().toString().substring(0, 8));
        payload.put("method", method);
        payload.put("params", params);

        try {
            RestClient.RequestBodySpec requestSpec = client.post()
                    .uri(validatedUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON);
            applyAuthHeader(requestSpec, authHeader);

            String rawBody = requestSpec
                    .body(objectMapper.writeValueAsString(payload))
                    .retrieve()
                    .body(String.class);

            if (rawBody == null || rawBody.isBlank()) {
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "外部 MCP Server 返回空响应: " + endpointUrl);
            }
            JsonNode root = objectMapper.readTree(rawBody);
            if (root.has("error") && !root.get("error").isNull()) {
                String rawErrMsg = root.get("error").path("message").asString("远端 MCP Server 返回 JSON-RPC 错误");
                String safeErrMsg = scrubAuthSecret(rawErrMsg, authHeader);
                if (safeErrMsg.length() > 240) {
                    safeErrMsg = safeErrMsg.substring(0, 240);
                }
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "远端 MCP 调用失败 [" + method + "]: " + safeErrMsg);
            }
            return root.path("result");
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            String rawErr = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            String safeErr = scrubAuthSecret(rawErr, authHeader);
            if (safeErr.length() > 240) {
                safeErr = safeErr.substring(0, 240);
            }
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "连接外部 MCP Server 失败 [" + endpointUrl + "]: " + safeErr, ex);
        }
    }

    /**
     * 脱敏远端 MCP 异常或 JSON-RPC 错误消息中可能回显的鉴权头、值或裸 Bearer Token。
     */
    public static String scrubAuthSecret(String message, String authHeader) {
        if (message == null || message.isEmpty()) {
            return "";
        }
        if (authHeader == null || authHeader.isBlank()) {
            return message;
        }
        String safe = message;
        String trimmedAuth = authHeader.trim();
        if (trimmedAuth.length() >= 4) {
            safe = safe.replace(trimmedAuth, "***");
        }
        String valuePart = trimmedAuth;
        int colonIdx = trimmedAuth.indexOf(':');
        if (colonIdx > 0 && colonIdx + 1 < trimmedAuth.length()) {
            valuePart = trimmedAuth.substring(colonIdx + 1).trim();
            if (valuePart.length() >= 4) {
                safe = safe.replace(valuePart, "***");
            }
        }
        if (valuePart.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String bareToken = valuePart.substring(7).trim();
            if (bareToken.length() >= 4) {
                safe = safe.replace(bareToken, "***");
            }
        }
        return safe;
    }

    private void applyAuthHeader(RestClient.RequestBodySpec spec, String authHeader) {
        if (authHeader == null || authHeader.isBlank()) {
            return;
        }
        String trimmed = authHeader.trim();
        int colonIdx = trimmed.indexOf(':');
        if (colonIdx > 0) {
            String headerName = trimmed.substring(0, colonIdx).trim();
            String headerValue = trimmed.substring(colonIdx + 1).trim();
            if (!headerName.isBlank() && !headerValue.isBlank()) {
                spec.header(headerName, headerValue);
                return;
            }
        }
        spec.header(HttpHeaders.AUTHORIZATION, trimmed);
    }
}
