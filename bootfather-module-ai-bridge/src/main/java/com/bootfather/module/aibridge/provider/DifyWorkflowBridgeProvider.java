package com.bootfather.module.aibridge.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.module.aibridge.seam.BridgeConnectorConfig;
import com.bootfather.module.aibridge.seam.BridgeInvokeResult;
import com.bootfather.module.aibridge.seam.ExternalAiBridgeProvider;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Dify 外部编排全模式适配器（统一兼容 Workflow / Chatbot / Chatflow / Agent Streaming 四类 Dify 应用）。
 *
 * <p>为何需要自动模式兼容：
 * <ul>
 *   <li>Workflow 应用使用 {@code POST /workflows/run}（{@code blocking}）；</li>
 *   <li>Chat / Chatflow 应用拒绝 {@code /workflows/run}（返回 {@code not_workflow_app}），需调用 {@code POST /chat-messages}；</li>
 *   <li>Agent 应用进一步拒绝 {@code blocking}（返回 {@code Agent App only supports streaming}），需以 {@code streaming} 接收并聚合 SSE 片段。</li>
 * </ul>
 * 本适配器可按 {@code appId} 前缀（{@code chat:} / {@code agent:}）直达对应模式，或在收到明确模式错误码时自动透明切换，
 * 同时保留 {@code mock://} 离线确定性仿真模式。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.ai-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class DifyWorkflowBridgeProvider implements ExternalAiBridgeProvider {

    public static final String PLATFORM_TYPE = "DIFY_WORKFLOW";

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;
    private final OutboundUrlGuard outboundUrlGuard;

    public DifyWorkflowBridgeProvider(ObjectMapper objectMapper) {
        this(objectMapper, OutboundUrlGuard.strictDefault());
    }

    @Autowired
    public DifyWorkflowBridgeProvider(ObjectMapper objectMapper,
                                      ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(objectMapper, outboundUrlGuardProvider == null
                ? OutboundUrlGuard.strictDefault()
                : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    public DifyWorkflowBridgeProvider(ObjectMapper objectMapper, OutboundUrlGuard outboundUrlGuard) {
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
        Map<String, Object> mergedInputs = new LinkedHashMap<>();
        if (inputs != null) {
            mergedInputs.putAll(inputs);
        }
        mergedInputs.putIfAbsent("query", sanitizedQuery);

        if (BridgeHttpSupport.isMockEndpoint(config.endpointUrl())) {
            String runId = "mock-dify-" + UUID.randomUUID().toString().substring(0, 8);
            String output = "[Dify Mock Workflow:" + config.connectorCode() + "] 已完成脱敏输入编排执行 -> " + sanitizedQuery;
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("status", "succeeded");
            raw.put("text", output);
            raw.put("echoInputs", mergedInputs);
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), output, raw, runId, latencyMs, true);
        }

        String appHint = config.appId() == null ? "" : config.appId().trim().toLowerCase(Locale.ROOT);
        if (appHint.startsWith("agent")) {
            return invokeChatStreaming(config, sanitizedQuery, inputs, startNanos);
        }
        if (appHint.startsWith("chat")) {
            return invokeChatBlockingWithAgentFallback(config, sanitizedQuery, inputs, startNanos);
        }

        Map<String, Object> wfPayload = new LinkedHashMap<>();
        wfPayload.put("inputs", mergedInputs);
        wfPayload.put("response_mode", "blocking");
        wfPayload.put("user", "bootfather-bridge");

        String difyBase = BridgeHttpSupport.stripKnownSuffix(
                config.endpointUrl(), "/workflows/run", "/chat-messages");
        String wfUrl = BridgeHttpSupport.joinUrl(difyBase, "/workflows/run");
        BridgeHttpSupport.HttpRawResult wfRes = BridgeHttpSupport.postJsonRaw(
                wfUrl,
                config.decryptedApiKey(),
                config.timeoutSeconds(),
                objectMapper.writeValueAsString(wfPayload),
                MediaType.APPLICATION_JSON_VALUE,
                "Dify Workflow",
                outboundUrlGuard);

        if (wfRes.statusCode() >= 200 && wfRes.statusCode() < 300) {
            return parseWorkflowResponse(config, wfRes.body(), startNanos);
        }

        // 若目标 App Key 实际绑定的是 Chat / Chatflow / Agent 应用，自动切换至 /chat-messages
        if (wfRes.statusCode() == 400 && wfRes.body().contains("not_workflow_app")) {
            return invokeChatBlockingWithAgentFallback(config, sanitizedQuery, inputs, startNanos);
        }

        throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                "调用外部 Dify Workflow 失败 [" + wfUrl + "] HTTP " + wfRes.statusCode() + ": " + wfRes.body());
    }

    private BridgeInvokeResult invokeChatBlockingWithAgentFallback(BridgeConnectorConfig config,
                                                                   String sanitizedQuery,
                                                                   Map<String, Object> inputs,
                                                                   long startNanos) {
        Map<String, Object> chatPayload = buildDifyChatPayload(sanitizedQuery, inputs, "blocking");

        String difyBase = BridgeHttpSupport.stripKnownSuffix(
                config.endpointUrl(), "/workflows/run", "/chat-messages");
        String chatUrl = BridgeHttpSupport.joinUrl(difyBase, "/chat-messages");
        BridgeHttpSupport.HttpRawResult chatRes = BridgeHttpSupport.postJsonRaw(
                chatUrl,
                config.decryptedApiKey(),
                config.timeoutSeconds(),
                objectMapper.writeValueAsString(chatPayload),
                MediaType.APPLICATION_JSON_VALUE,
                "Dify Chat",
                outboundUrlGuard);

        if (chatRes.statusCode() >= 200 && chatRes.statusCode() < 300) {
            JsonNode root = objectMapper.readTree(chatRes.body());
            String runId = root.path("message_id").asString(root.path("task_id").asString(""));
            String answer = root.path("answer").asString("");
            Map<String, Object> rawOutputs = new LinkedHashMap<>();
            rawOutputs.put("mode", "chat_blocking");
            rawOutputs.put("conversation_id", root.path("conversation_id").asString(""));
            rawOutputs.put("message_id", runId);
            rawOutputs.put("answer", answer);
            attachDifyMetadata(root.path("metadata"), rawOutputs);
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(),
                    answer.isBlank() ? chatRes.body() : answer, rawOutputs, runId, latencyMs, false);
        }

        // Dify Agent 应用强制要求 streaming SSE 模式
        if (chatRes.statusCode() == 400 && chatRes.body().toLowerCase(Locale.ROOT).contains("streaming")) {
            return invokeChatStreaming(config, sanitizedQuery, inputs, startNanos);
        }

        throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                "调用外部 Dify Chat 失败 [" + chatUrl + "] HTTP " + chatRes.statusCode() + ": " + chatRes.body());
    }

    private BridgeInvokeResult invokeChatStreaming(BridgeConnectorConfig config,
                                                   String sanitizedQuery,
                                                   Map<String, Object> inputs,
                                                   long startNanos) {
        Map<String, Object> chatPayload = buildDifyChatPayload(sanitizedQuery, inputs, "streaming");

        String difyBase = BridgeHttpSupport.stripKnownSuffix(
                config.endpointUrl(), "/workflows/run", "/chat-messages");
        String chatUrl = BridgeHttpSupport.joinUrl(difyBase, "/chat-messages");
        BridgeHttpSupport.HttpRawResult sseRes = BridgeHttpSupport.postJsonRaw(
                chatUrl,
                config.decryptedApiKey(),
                config.timeoutSeconds(),
                objectMapper.writeValueAsString(chatPayload),
                MediaType.TEXT_EVENT_STREAM_VALUE,
                "Dify Agent Stream",
                outboundUrlGuard);

        if (sseRes.statusCode() < 200 || sseRes.statusCode() >= 300) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "调用外部 Dify Agent Stream 失败 [" + chatUrl + "] HTTP "
                            + sseRes.statusCode() + ": " + sseRes.body());
        }

        return parseSseChatResponse(config, sseRes.body(), startNanos);
    }

    private Map<String, Object> buildDifyChatPayload(String sanitizedQuery,
                                                     Map<String, Object> inputs,
                                                     String responseMode) {
        Map<String, Object> filteredInputs = new LinkedHashMap<>();
        String conversationId = "";
        if (inputs != null) {
            for (Map.Entry<String, Object> entry : inputs.entrySet()) {
                if ("conversation_id".equals(entry.getKey()) && entry.getValue() != null) {
                    conversationId = String.valueOf(entry.getValue()).trim();
                } else {
                    filteredInputs.put(entry.getKey(), entry.getValue());
                }
            }
        }
        Map<String, Object> chatPayload = new LinkedHashMap<>();
        chatPayload.put("inputs", filteredInputs);
        chatPayload.put("query", sanitizedQuery);
        chatPayload.put("response_mode", responseMode);
        chatPayload.put("user", "bootfather-bridge");
        if (!conversationId.isBlank()) {
            chatPayload.put("conversation_id", conversationId);
        }
        return chatPayload;
    }

    BridgeInvokeResult parseSseChatResponse(BridgeConnectorConfig config, String sseBody, long startNanos) {
        StringBuilder agentMessageBuilder = new StringBuilder();
        StringBuilder messageBuilder = new StringBuilder();
        StringBuilder thoughtBuilder = new StringBuilder();
        String messageId = "";
        String conversationId = "";
        int chunkCount = 0;
        JsonNode messageEndMetadata = null;

        for (String line : sseBody.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("data:")) {
                continue;
            }
            String jsonPart = trimmed.substring(5).trim();
            if (jsonPart.isEmpty() || "[DONE]".equals(jsonPart)) {
                continue;
            }
            JsonNode node;
            try {
                node = objectMapper.readTree(jsonPart);
            } catch (Exception ignored) {
                // 跳过非 JSON 心跳帧（如 event: ping）
                continue;
            }
            String event = node.path("event").asString("");
            if ("error".equals(event)) {
                String errCode = node.path("code").asString("dify_stream_error");
                String errMsg = node.path("message").asString(jsonPart);
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "Dify 流式执行报错 [" + errCode + "]: " + errMsg);
            }
            if (messageId.isBlank()) {
                messageId = node.path("message_id").asString(node.path("task_id").asString(""));
            }
            if (conversationId.isBlank()) {
                conversationId = node.path("conversation_id").asString("");
            }
            // WHY: Dify Agent apps emit both `agent_message` chunks AND a mirrored `message` frame;
            // accumulate them separately to prevent duplicating the final answer text.
            if ("agent_message".equals(event)) {
                String piece = node.path("answer").asString("");
                if (!piece.isEmpty()) {
                    agentMessageBuilder.append(piece);
                    chunkCount++;
                }
            } else if ("message".equals(event)) {
                String piece = node.path("answer").asString("");
                if (!piece.isEmpty()) {
                    messageBuilder.append(piece);
                    chunkCount++;
                }
            } else if ("agent_thought".equals(event)) {
                String thought = node.path("thought").asString("");
                if (!thought.isEmpty()) {
                    thoughtBuilder.append(thought);
                }
            } else if ("message_end".equals(event) && node.has("metadata")) {
                messageEndMetadata = node.path("metadata");
            }
        }

        String finalAnswer = !agentMessageBuilder.isEmpty()
                ? agentMessageBuilder.toString().trim()
                : messageBuilder.toString().trim();
        if (finalAnswer.isBlank()) {
            finalAnswer = thoughtBuilder.toString().trim();
        }
        Map<String, Object> rawOutputs = new LinkedHashMap<>();
        rawOutputs.put("mode", "agent_streaming");
        rawOutputs.put("conversation_id", conversationId);
        rawOutputs.put("message_id", messageId);
        rawOutputs.put("chunk_count", chunkCount);
        rawOutputs.put("answer", finalAnswer);
        attachDifyMetadata(messageEndMetadata, rawOutputs);
        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), finalAnswer,
                rawOutputs, messageId, latencyMs, false);
    }

    private void attachDifyMetadata(JsonNode metadataNode, Map<String, Object> rawOutputs) {
        if (metadataNode == null || !metadataNode.isObject()) {
            return;
        }
        JsonNode usageNode = metadataNode.path("usage");
        if (usageNode != null && usageNode.isObject()) {
            rawOutputs.put("usage", objectMapper.convertValue(usageNode, MAP_TYPE));
        }
        JsonNode retrieverNode = metadataNode.path("retriever_resources");
        if (retrieverNode != null && retrieverNode.isArray() && !retrieverNode.isEmpty()) {
            rawOutputs.put("retriever_resources", objectMapper.convertValue(retrieverNode, Object.class));
        }
    }

    private BridgeInvokeResult parseWorkflowResponse(BridgeConnectorConfig config, String rawResponse, long startNanos) {
        JsonNode root = objectMapper.readTree(rawResponse);
        String runId = root.path("workflow_run_id").asString(root.path("task_id").asString(""));
        JsonNode outputsNode = root.path("data").path("outputs");
        Map<String, Object> rawOutputs = (outputsNode != null && outputsNode.isObject())
                ? objectMapper.convertValue(outputsNode, MAP_TYPE)
                : Collections.emptyMap();

        String outputText = extractOutputText(root, outputsNode);
        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), outputText,
                rawOutputs, runId, latencyMs, false);
    }

    private String extractOutputText(JsonNode root, JsonNode outputsNode) {
        if (outputsNode != null && outputsNode.isObject()) {
            for (String candidateKey : new String[]{"text", "result", "answer", "output"}) {
                JsonNode node = outputsNode.get(candidateKey);
                if (node != null && !node.isNull() && !node.asString("").isBlank()) {
                    return node.asString("");
                }
            }
            Iterator<Map.Entry<String, JsonNode>> iterator = outputsNode.properties().iterator();
            if (iterator.hasNext()) {
                JsonNode firstVal = iterator.next().getValue();
                if (firstVal.isString()) {
                    return firstVal.asString("");
                }
                return objectMapper.writeValueAsString(firstVal);
            }
        }
        String fallback = root.path("answer").asString(root.path("output").asString(""));
        return fallback.isBlank() ? objectMapper.writeValueAsString(root) : fallback;
    }
}
