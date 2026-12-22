package com.bootfather.module.aibridge.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.module.aibridge.seam.BridgeConnectorConfig;
import com.bootfather.module.aibridge.seam.BridgeInvokeResult;
import com.bootfather.module.aibridge.seam.ExternalAiBridgeProvider;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * RAGFlow 知识库检索与对话助手适配器（严格对齐官方 HTTP API 规范）。
 *
 * <p>支持两种运行模式：
 * <ul>
 *   <li>知识库混合检索（默认）：调用 {@code POST {endpointUrl}/api/v1/retrieval}，以 {@code page_size} 控制返回切片数，
 *       保留高召回向量候选池 {@code top_k >= 1024}，并透传 {@code similarity_threshold}、{@code vector_similarity_weight}、
 *       {@code keyword} 等混合检索参数；</li>
 *   <li>对话助手模式（{@code appId} 以 {@code chat:} 开头或 {@code inputs.chat_id} 指定）：调用
 *       {@code POST {endpointUrl}/api/v1/chats/{chat_id}/completions}，支持 {@code session_id} 多轮会话；</li>
 *   <li>{@code mock://} 离线确定性仿真模式，零外部依赖即可跑通企业检索桥接闭环。</li>
 * </ul>
 * 针对 RAGFlow 协议在鉴权失败/知识库不存在时仍返回 HTTP 200 且 {@code code != 0} 的特性，本适配器强制校验业务状态码避免静默吞错。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.ai-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class RagFlowBridgeProvider implements ExternalAiBridgeProvider {

    public static final String PLATFORM_TYPE = "RAGFLOW_RETRIEVER";

    private static final int DEFAULT_PAGE_SIZE = 5;
    private static final int DEFAULT_VECTOR_CANDIDATE_POOL = 1024;
    private static final Set<String> RESERVED_RETRIEVAL_KEYS = Set.of(
            "dataset_ids", "datasetIds", "top_k", "topK", "page_size", "pageSize",
            "vector_top_k", "vectorTopK", "chat_id", "chatId", "question", "stream"
    );

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;
    private final OutboundUrlGuard outboundUrlGuard;

    public RagFlowBridgeProvider(ObjectMapper objectMapper) {
        this(objectMapper, OutboundUrlGuard.strictDefault());
    }

    @Autowired
    public RagFlowBridgeProvider(ObjectMapper objectMapper,
                                 ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(objectMapper, outboundUrlGuardProvider == null
                ? OutboundUrlGuard.strictDefault()
                : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    public RagFlowBridgeProvider(ObjectMapper objectMapper, OutboundUrlGuard outboundUrlGuard) {
        this.objectMapper = objectMapper;
        this.outboundUrlGuard = outboundUrlGuard == null ? OutboundUrlGuard.strictDefault() : outboundUrlGuard;
    }

    @Override
    public String platformType() {
        return PLATFORM_TYPE;
    }

    @Override
    public BridgeInvokeResult invoke(BridgeConnectorConfig config, String sanitizedQuery, Map<String, Object> inputs) {
        long startNanos = System.nanoTime();
        String chatId = resolveChatId(config, inputs);
        List<String> datasetIds = resolveDatasetIds(config, inputs);

        if (BridgeHttpSupport.isMockEndpoint(config.endpointUrl())) {
            String runId = "mock-ragflow-" + UUID.randomUUID().toString().substring(0, 8);
            String snippet = "[RAGFlow Mock Chunk] 针对脱敏问题「" + sanitizedQuery + "」命中企业知识片段（datasets=" + datasetIds + "）";
            Map<String, Object> mockChunk = new LinkedHashMap<>();
            mockChunk.put("content", snippet);
            mockChunk.put("document_keyword", "enterprise-policy-handbook.pdf");
            mockChunk.put("similarity", 0.94);
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("total", 1);
            raw.put("chunks", List.of(mockChunk));
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), snippet, raw, runId, latencyMs, true);
        }

        if (chatId != null) {
            return invokeChatAssistant(config, chatId, sanitizedQuery, inputs, startNanos);
        }
        return invokeRetrieval(config, datasetIds, sanitizedQuery, inputs, startNanos);
    }

    private BridgeInvokeResult invokeRetrieval(BridgeConnectorConfig config,
                                               List<String> datasetIds,
                                               String sanitizedQuery,
                                               Map<String, Object> inputs,
                                               long startNanos) {
        int pageSize = resolvePageSize(inputs);
        int vectorTopK = resolveVectorTopK(inputs, pageSize);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("question", sanitizedQuery);
        if (!datasetIds.isEmpty()) {
            payload.put("dataset_ids", datasetIds);
        }
        payload.put("page", resolvePage(inputs));
        payload.put("page_size", pageSize);
        payload.put("top_k", vectorTopK);
        if (inputs != null) {
            for (Map.Entry<String, Object> entry : inputs.entrySet()) {
                if (!RESERVED_RETRIEVAL_KEYS.contains(entry.getKey()) && !"page".equals(entry.getKey())) {
                    payload.put(entry.getKey(), entry.getValue());
                }
            }
        }

        String ragBase = BridgeHttpSupport.stripKnownSuffix(config.endpointUrl(), "/api/v1/retrieval");
        String targetUrl = BridgeHttpSupport.joinUrl(ragBase, "/api/v1/retrieval");
        String rawResponse = BridgeHttpSupport.postJson(
                targetUrl,
                config.decryptedApiKey(),
                config.timeoutSeconds(),
                objectMapper.writeValueAsString(payload),
                "RAGFlow Retriever",
                outboundUrlGuard);

        JsonNode root = objectMapper.readTree(rawResponse);
        assertRagFlowSuccess(root, targetUrl);

        JsonNode dataNode = root.path("data");
        Map<String, Object> rawOutputs = (dataNode != null && dataNode.isObject())
                ? objectMapper.convertValue(dataNode, MAP_TYPE)
                : Collections.emptyMap();

        String outputText = formatChunks(dataNode, root);
        String runId = root.path("request_id").asString("ragflow-" + UUID.randomUUID().toString().substring(0, 8));
        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), outputText, rawOutputs, runId, latencyMs, false);
    }

    private BridgeInvokeResult invokeChatAssistant(BridgeConnectorConfig config,
                                                   String chatId,
                                                   String sanitizedQuery,
                                                   Map<String, Object> inputs,
                                                   long startNanos) {
        String safeChatId = BridgeHttpSupport.validateSafePathSegment(chatId, "RAGFlow chat_id");
        String ragBase = BridgeHttpSupport.stripKnownSuffix(config.endpointUrl(), "/api/v1/retrieval");
        String resolvedSessionId = null;
        if (inputs != null) {
            Object rawSession = inputs.containsKey("session_id") ? inputs.get("session_id") : inputs.get("sessionId");
            if (rawSession != null && !rawSession.toString().isBlank()) {
                resolvedSessionId = rawSession.toString().trim();
            }
        }
        // RAGFlow v0.21+ 在 /chats/{chat_id}/completions 缺省 session_id 时会丢弃 question 导致空回答，
        // 未传入 session_id 时自动先调用 /chats/{chat_id}/sessions 建立会话并在 rawOutputs 中回传供多轮复用。
        if (resolvedSessionId == null) {
            String sessionUrl = BridgeHttpSupport.joinUrl(ragBase, "/api/v1/chats/" + safeChatId + "/sessions");
            String sessionResp = BridgeHttpSupport.postJson(
                    sessionUrl,
                    config.decryptedApiKey(),
                    config.timeoutSeconds(),
                    objectMapper.writeValueAsString(Map.of("name", "bootfather-" + UUID.randomUUID().toString().substring(0, 8))),
                    "RAGFlow Chat Session",
                    outboundUrlGuard);
            JsonNode sessionRoot = objectMapper.readTree(sessionResp);
            assertRagFlowSuccess(sessionRoot, sessionUrl);
            resolvedSessionId = sessionRoot.path("data").path("id").asString("");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("question", sanitizedQuery);
        payload.put("stream", false);
        if (resolvedSessionId != null && !resolvedSessionId.isBlank()) {
            payload.put("session_id", resolvedSessionId);
        }

        String targetUrl = BridgeHttpSupport.joinUrl(ragBase, "/api/v1/chats/" + safeChatId + "/completions");
        String rawResponse = BridgeHttpSupport.postJson(
                targetUrl,
                config.decryptedApiKey(),
                config.timeoutSeconds(),
                objectMapper.writeValueAsString(payload),
                "RAGFlow Chat Assistant",
                outboundUrlGuard);

        JsonNode root = objectMapper.readTree(rawResponse);
        assertRagFlowSuccess(root, targetUrl);

        JsonNode dataNode = root.path("data");
        Map<String, Object> rawOutputs = (dataNode != null && dataNode.isObject())
                ? new LinkedHashMap<>(objectMapper.convertValue(dataNode, MAP_TYPE))
                : new LinkedHashMap<>();
        if (resolvedSessionId != null && !resolvedSessionId.isBlank()) {
            rawOutputs.putIfAbsent("session_id", resolvedSessionId);
        }
        String answer = dataNode.path("answer").asString("");
        if (answer.isBlank()) {
            answer = objectMapper.writeValueAsString(root);
        }
        String runId = dataNode.path("id").asString(
                dataNode.path("session_id").asString("ragflow-chat-" + UUID.randomUUID().toString().substring(0, 8)));
        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), answer.trim(), rawOutputs, runId, latencyMs, false);
    }

    /**
     * RAGFlow 在业务报错（如鉴权失败 code=109、知识库不存在 code=102、文档未解析）时依然返回 HTTP 200，
     * 必须显式检查响应体 {@code code == 0}，否则会静默把错误 JSON 当作检索正文透出给上层。
     */
    private void assertRagFlowSuccess(JsonNode root, String targetUrl) {
        if (root != null && root.has("code")) {
            int code = root.path("code").asInt(0);
            if (code != 0) {
                String msg = root.path("message").asString("未知业务错误");
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "RAGFlow 业务调用失败 [" + targetUrl + "] code=" + code + ": " + msg);
            }
        }
    }

    private String resolveChatId(BridgeConnectorConfig config, Map<String, Object> inputs) {
        String configuredAppId = config.appId() == null ? "" : config.appId().trim();
        boolean configuredChatMode = configuredAppId.toLowerCase(Locale.ROOT).startsWith("chat:")
                && configuredAppId.length() > 5;
        String configuredChatId = configuredChatMode ? configuredAppId.substring(5).trim() : null;

        String requestedChatId = null;
        if (inputs != null) {
            Object raw = inputs.containsKey("chat_id") ? inputs.get("chat_id") : inputs.get("chatId");
            if (raw != null && !raw.toString().isBlank()) {
                requestedChatId = raw.toString().trim();
            }
        }
        if (configuredChatMode) {
            if (requestedChatId != null && !requestedChatId.equals(configuredChatId)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止越权覆盖连接器已绑定的 RAGFlow chat_id: " + requestedChatId);
            }
            return configuredChatId;
        }
        if (!configuredAppId.isBlank() && requestedChatId != null) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "当前 RAGFlow 连接器已绑定知识库数据集范围，禁止通过 inputs.chat_id 切换为对话助手");
        }
        return requestedChatId;
    }

    private List<String> resolveDatasetIds(BridgeConnectorConfig config, Map<String, Object> inputs) {
        List<String> allowedDatasets = new ArrayList<>();
        if (config.appId() != null && !config.appId().isBlank()
                && !config.appId().trim().toLowerCase(Locale.ROOT).startsWith("chat:")) {
            for (String token : config.appId().split(",")) {
                if (!token.isBlank()) {
                    allowedDatasets.add(token.trim());
                }
            }
        }
        List<String> requested = new ArrayList<>();
        if (inputs != null) {
            Object raw = inputs.get("dataset_ids");
            if (raw == null) {
                raw = inputs.get("datasetIds");
            }
            if (raw instanceof List<?> list) {
                for (Object item : list) {
                    if (item != null && !item.toString().isBlank()) {
                        requested.add(item.toString().trim());
                    }
                }
            } else if (raw instanceof String str && !str.isBlank()) {
                for (String token : str.split(",")) {
                    if (!token.isBlank()) {
                        requested.add(token.trim());
                    }
                }
            }
        }
        if (!requested.isEmpty()) {
            if (!allowedDatasets.isEmpty()) {
                Set<String> allowSet = Set.copyOf(allowedDatasets);
                for (String ds : requested) {
                    if (!allowSet.contains(ds)) {
                        throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                                "请求的 RAGFlow dataset_id 超出连接器已授权范围: " + ds);
                    }
                }
            }
            return requested;
        }
        return allowedDatasets;
    }

    private int resolvePage(Map<String, Object> inputs) {
        if (inputs == null) {
            return 1;
        }
        Object raw = inputs.get("page");
        if (raw instanceof Number num) {
            return Math.max(1, num.intValue());
        }
        return 1;
    }

    private int resolvePageSize(Map<String, Object> inputs) {
        if (inputs == null) {
            return DEFAULT_PAGE_SIZE;
        }
        Object raw = inputs.containsKey("page_size") ? inputs.get("page_size")
                : inputs.containsKey("pageSize") ? inputs.get("pageSize")
                : inputs.containsKey("top_k") ? inputs.get("top_k")
                : inputs.get("topK");
        if (raw instanceof Number num) {
            return Math.min(50, Math.max(1, num.intValue()));
        }
        return DEFAULT_PAGE_SIZE;
    }

    private int resolveVectorTopK(Map<String, Object> inputs, int pageSize) {
        if (inputs != null) {
            Object raw = inputs.containsKey("vector_top_k") ? inputs.get("vector_top_k") : inputs.get("vectorTopK");
            if (raw instanceof Number num) {
                return Math.max(pageSize, Math.min(4096, num.intValue()));
            }
        }
        return Math.max(DEFAULT_VECTOR_CANDIDATE_POOL, pageSize);
    }

    private String formatChunks(JsonNode dataNode, JsonNode root) {
        JsonNode chunks = dataNode.path("chunks");
        if (chunks != null && chunks.isArray() && !chunks.isEmpty()) {
            List<String> lines = new ArrayList<>();
            int idx = 1;
            for (JsonNode chunk : chunks) {
                String content = chunk.path("content").asString(chunk.path("content_with_weight").asString(""));
                if (!content.isBlank()) {
                    String doc = chunk.path("document_keyword").asString("");
                    if (doc.isBlank()) {
                        doc = chunk.path("document_name").asString("");
                    }
                    String simSuffix = chunk.has("similarity") && chunk.path("similarity").isNumber()
                            ? String.format(Locale.ROOT, "[sim=%.2f]", chunk.path("similarity").asDouble())
                            : "";
                    String prefix = doc.isBlank()
                            ? "[" + idx + "]" + simSuffix + " "
                            : "[" + idx + "][" + doc + "]" + simSuffix + " ";
                    lines.add(prefix + content.trim());
                    idx++;
                }
            }
            if (!lines.isEmpty()) {
                return String.join("\n", lines);
            }
        }
        return objectMapper.writeValueAsString(root);
    }
}
