package com.bootfather.module.aibridge.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.security.SafeOutboundHttpFactory;
import com.bootfather.module.aibridge.seam.BridgeConnectorConfig;
import com.bootfather.module.aibridge.seam.BridgeInvokeResult;
import com.bootfather.module.aibridge.seam.ExternalAiBridgeProvider;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 阿里云百炼（Bailian）双形态适配器：
 * <ul>
 *   <li>传统百炼应用（Classic App）：调用 {@code POST {endpointUrl}/api/v1/apps/{appId}/completion}；</li>
 *   <li>新版托管智能体（Managed Agent / AgentStudio）：当 {@code appId} 以 {@code agent_} 开头或
 *       {@code endpointUrl} 指向 {@code maas.aliyuncs.com}/{@code agentstudio} 时，按官方文档编排
 *       {@code POST /sessions} ➔ {@code POST /sessions/{id}/events} ➔ {@code GET /sessions/{id}/events/stream}
 *       并在收到 {@code session_status=idle|completed|failed|terminated} 时立刻截止流式连接。</li>
 * </ul>
 *
 * <p>通过纯 HTTP 契约对接，严禁在插件模块中直接引入 {@code com.alibaba.cloud.ai.*} SDK。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.ai-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class BailianAppBridgeProvider implements ExternalAiBridgeProvider {

    public static final String PLATFORM_TYPE = "BAILIAN_APP";

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private static final Set<String> TERMINAL_SESSION_STATUSES = Set.of(
            "idle", "completed", "failed", "terminated", "error", "cancelled");

    private final ObjectMapper objectMapper;
    private final OutboundUrlGuard outboundUrlGuard;

    public BailianAppBridgeProvider(ObjectMapper objectMapper) {
        this(objectMapper, OutboundUrlGuard.strictDefault());
    }

    @Autowired
    public BailianAppBridgeProvider(ObjectMapper objectMapper,
                                    ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(objectMapper, outboundUrlGuardProvider == null
                ? OutboundUrlGuard.strictDefault()
                : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    public BailianAppBridgeProvider(ObjectMapper objectMapper, OutboundUrlGuard outboundUrlGuard) {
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
        String appId = config.appId() == null ? "" : config.appId().trim();

        if (BridgeHttpSupport.isMockEndpoint(config.endpointUrl())) {
            String effectiveAppId = appId.isBlank() ? "demo-bailian-app" : appId;
            String runId = "mock-bailian-" + UUID.randomUUID().toString().substring(0, 8);
            String output = "[Bailian Mock App:" + effectiveAppId + "] 脱敏问题回答 -> " + sanitizedQuery;
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("appId", effectiveAppId);
            raw.put("text", output);
            raw.put("finish_reason", "stop");
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), output, raw, runId, latencyMs, true);
        }

        if (appId.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "BAILIAN_APP 连接器必须配置 appId");
        }

        if (isManagedAgentMode(config.endpointUrl(), appId)) {
            return invokeManagedAgent(config, appId, sanitizedQuery, inputs, startNanos);
        }
        return invokeClassicApp(config, appId, sanitizedQuery, inputs, startNanos);
    }

    private boolean isManagedAgentMode(String endpointUrl, String appId) {
        String lowerUrl = endpointUrl == null ? "" : endpointUrl.trim().toLowerCase(Locale.ROOT);
        String lowerApp = appId.toLowerCase(Locale.ROOT);
        return lowerApp.startsWith("agent_")
                || lowerUrl.contains("/agentstudio")
                || lowerUrl.contains(".maas.aliyuncs.com");
    }

    private BridgeInvokeResult invokeClassicApp(BridgeConnectorConfig config,
                                                String appId,
                                                String sanitizedQuery,
                                                Map<String, Object> inputs,
                                                long startNanos) {
        Map<String, Object> inputNode = new LinkedHashMap<>();
        inputNode.put("prompt", sanitizedQuery);
        if (inputs != null && !inputs.isEmpty()) {
            inputNode.put("biz_params", inputs);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("input", inputNode);
        payload.put("parameters", Collections.emptyMap());

        String safeAppId = BridgeHttpSupport.validateSafePathSegment(appId, "百炼 appId");
        String bailianBase = BridgeHttpSupport.stripKnownSuffix(config.endpointUrl(), "/api/v1/apps");
        String targetUrl = BridgeHttpSupport.joinUrl(bailianBase, "/api/v1/apps/" + safeAppId + "/completion");
        String rawResponse = BridgeHttpSupport.postJson(
                targetUrl,
                config.decryptedApiKey(),
                config.timeoutSeconds(),
                objectMapper.writeValueAsString(payload),
                "Alibaba Cloud Bailian App",
                outboundUrlGuard);

        JsonNode root = objectMapper.readTree(rawResponse);
        JsonNode outputNode = root.path("output");
        String outputText = outputNode.path("text").asString("");
        if (outputText.isBlank()) {
            outputText = objectMapper.writeValueAsString(root);
        }
        Map<String, Object> rawOutputs = (outputNode != null && outputNode.isObject())
                ? objectMapper.convertValue(outputNode, MAP_TYPE)
                : Collections.emptyMap();
        String runId = root.path("request_id").asString("");
        long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new BridgeInvokeResult(PLATFORM_TYPE, config.connectorCode(), outputText, rawOutputs, runId, latencyMs, false);
    }

    /**
     * 调用阿里云百炼新版 Managed Agent（AgentStudio）会话与事件流接口。
     *
     * <p>WHY: 百炼 Managed Agent 的 SSE 流（{@code /sessions/{id}/events/stream}）在单轮回复结束后默认保持长连接，
     * 因此必须逐行流式读取并在观察到 {@code session_status=idle|completed|failed|terminated} 时主动关闭底层流，
     * 避免阻塞到读取超时；临时创建的会话在结束后自动归档，支持调用方通过 {@code inputs.session_id} 复用多轮会话。</p>
     */
    private BridgeInvokeResult invokeManagedAgent(BridgeConnectorConfig config,
                                                  String agentId,
                                                  String sanitizedQuery,
                                                  Map<String, Object> inputs,
                                                  long startNanos) {
        String agentStudioBase = normalizeAgentStudioBase(config.endpointUrl());
        String apiKey = config.decryptedApiKey();
        int timeoutSec = Math.min(180, Math.max(5, config.timeoutSeconds()));

        String callerSessionId = extractStringInput(inputs, "session_id");
        boolean ephemeralSession = callerSessionId.isBlank();
        String sessionId = ephemeralSession
                ? ""
                : BridgeHttpSupport.validateSafePathSegment(callerSessionId, "百炼 session_id");
        String environmentId = extractStringInput(inputs, "environment_id");

        if (ephemeralSession) {
            if (environmentId.isBlank()) {
                environmentId = discoverFirstActiveEnvironmentId(agentStudioBase, apiKey, timeoutSec);
            }
            sessionId = createManagedAgentSession(
                    agentStudioBase, apiKey, timeoutSec, agentId, environmentId, config.connectorCode());
        }

        try {
            Map<String, Object> textPart = Map.of("type", "text", "text", sanitizedQuery);
            Map<String, Object> userMsg = new LinkedHashMap<>();
            userMsg.put("role", "user");
            userMsg.put("type", "message");
            userMsg.put("content", List.of(textPart));
            Map<String, Object> eventPayload = Map.of("input", List.of(userMsg));

            String sendUrl = BridgeHttpSupport.joinUrl(agentStudioBase, "/sessions/" + sessionId + "/events");
            String sendResp = BridgeHttpSupport.postJson(
                    sendUrl, apiKey, timeoutSec, objectMapper.writeValueAsString(eventPayload),
                    "Bailian Managed Agent SendEvent", outboundUrlGuard);
            JsonNode sendRoot = objectMapper.readTree(sendResp);
            String requestId = sendRoot.path("request_id").asString("");

            ManagedAgentTurnResult turnResult = streamManagedAgentTurn(
                    agentStudioBase, apiKey, timeoutSec, sessionId);

            String answer = turnResult.assistantText();
            if (answer.isBlank()) {
                answer = fetchLatestAssistantMessage(agentStudioBase, apiKey, timeoutSec, sessionId);
            }
            if (answer.isBlank()) {
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "百炼 Managed Agent 未返回文本回复 [sessionId=" + sessionId + "]");
            }

            Map<String, Object> rawOutputs = new LinkedHashMap<>();
            rawOutputs.put("mode", "bailian_managed_agent");
            rawOutputs.put("agent_id", agentId);
            rawOutputs.put("session_id", sessionId);
            if (!environmentId.isBlank()) {
                rawOutputs.put("environment_id", environmentId);
            }
            if (!turnResult.reasoning().isBlank()) {
                rawOutputs.put("reasoning", turnResult.reasoning());
            }
            if (turnResult.stopReason() != null && !turnResult.stopReason().isBlank()) {
                rawOutputs.put("stop_reason", turnResult.stopReason());
            }
            if (turnResult.usage() != null && !turnResult.usage().isEmpty()) {
                rawOutputs.put("turn_usage", turnResult.usage());
            }
            rawOutputs.put("text", answer);

            String externalRunId = !turnResult.messageId().isBlank()
                    ? turnResult.messageId()
                    : (!requestId.isBlank() ? requestId : sessionId);
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            return new BridgeInvokeResult(
                    PLATFORM_TYPE, config.connectorCode(), answer, rawOutputs, externalRunId, latencyMs, false);
        } finally {
            boolean keepSession = inputs != null && Boolean.TRUE.equals(inputs.get("keep_session"));
            if (ephemeralSession && !keepSession && !sessionId.isBlank()) {
                archiveSessionQuietly(agentStudioBase, apiKey, sessionId);
            }
        }
    }

    private String normalizeAgentStudioBase(String endpointUrl) {
        String base = BridgeHttpSupport.stripKnownSuffix(endpointUrl, "/api/v1/apps");
        if (base.toLowerCase(Locale.ROOT).endsWith("/agentstudio")) {
            return base;
        }
        if (base.toLowerCase(Locale.ROOT).endsWith("/api/v1")) {
            return base + "/agentstudio";
        }
        return base + "/api/v1/agentstudio";
    }

    private String discoverFirstActiveEnvironmentId(String agentStudioBase, String apiKey, int timeoutSec) {
        String url = BridgeHttpSupport.joinUrl(agentStudioBase, "/environments");
        BridgeHttpSupport.HttpRawResult res = BridgeHttpSupport.getRaw(
                url, apiKey, Math.min(timeoutSec, 15), "application/json",
                "Bailian Managed Agent Environments", outboundUrlGuard);
        if (res.statusCode() < 200 || res.statusCode() >= 300 || res.body().isBlank()) {
            return "";
        }
        try {
            JsonNode data = objectMapper.readTree(res.body()).path("data");
            if (data.isArray()) {
                for (JsonNode env : data) {
                    if (env.path("archived_at").isNull() || env.path("archived_at").asString("").isBlank()) {
                        String id = env.path("id").asString("");
                        if (!id.isBlank()) {
                            return id;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // 忽略解析异常，交给创建会话接口返回具体错误
        }
        return "";
    }

    private String createManagedAgentSession(String agentStudioBase,
                                             String apiKey,
                                             int timeoutSec,
                                             String agentId,
                                             String environmentId,
                                             String connectorCode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agent", agentId);
        if (environmentId != null && !environmentId.isBlank()) {
            body.put("environment_id", environmentId);
        }
        body.put("title", "BootFather Bridge " + connectorCode);

        String url = BridgeHttpSupport.joinUrl(agentStudioBase, "/sessions");
        String resp = BridgeHttpSupport.postJson(
                url, apiKey, timeoutSec, objectMapper.writeValueAsString(body),
                "Bailian Managed Agent CreateSession", outboundUrlGuard);
        String sessionId = objectMapper.readTree(resp).path("id").asString("");
        if (sessionId.isBlank()) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "百炼 Managed Agent 创建会话成功但未返回 session id: " + resp);
        }
        return BridgeHttpSupport.validateSafePathSegment(sessionId, "Bailian sessionId");
    }

    private ManagedAgentTurnResult streamManagedAgentTurn(String agentStudioBase,
                                                          String apiKey,
                                                          int timeoutSec,
                                                          String sessionId) {
        String streamUrl = BridgeHttpSupport.joinUrl(agentStudioBase, "/sessions/" + sessionId + "/events/stream");
        URI safeStreamUri = BridgeHttpSupport.validateOutboundUri(
                streamUrl, outboundUrlGuard, "Bailian Managed Agent EventStream");
        StringBuilder assistantText = new StringBuilder();
        StringBuilder reasoningText = new StringBuilder();
        String messageId = "";
        String stopReason = "";
        Map<String, Object> usage = Collections.emptyMap();

        // 复用统一防 SSRF 流式 OkHttpClient（DNS 固定解析 + 禁用 3xx 重定向 + 共享连接池），杜绝 DNS Rebinding TOCTOU
        OkHttpClient streamClient = SafeOutboundHttpFactory.createStreamingOkHttpClient(
                outboundUrlGuard,
                "Bailian Managed Agent EventStream",
                Duration.ofSeconds(Math.min(15, timeoutSec)),
                Duration.ofSeconds(timeoutSec));
        Request.Builder reqBuilder = new Request.Builder()
                .url(safeStreamUri.toString())
                .header("Accept", "text/event-stream")
                .get();
        if (apiKey != null && !apiKey.isBlank()) {
            String trimmed = apiKey.trim();
            reqBuilder.header("Authorization",
                    trimmed.regionMatches(true, 0, "Bearer ", 0, 7) ? trimmed : "Bearer " + trimmed);
        }

        Call call = streamClient.newCall(reqBuilder.build());
        try (Response response = call.execute()) {
            int status = response.code();
            ResponseBody responseBody = response.body();
            if (status < 200 || status >= 300) {
                String errBody = responseBody == null
                        ? ""
                        : SafeOutboundHttpFactory.readBoundedUtf8(responseBody.byteStream(), 64L * 1024L);
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "订阅百炼 Managed Agent 事件流失败 [" + streamUrl + "] HTTP " + status + ": " + errBody);
            }
            if (responseBody == null) {
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "订阅百炼 Managed Agent 事件流返回空响应体 [" + streamUrl + "]");
            }

            // 用虚拟看门狗线程兜底整条 SSE 读取总时长，超时后主动取消 OkHttp Call 并关闭底层流，防慢速流挂死泄漏
            AtomicBoolean streamTimedOut = new AtomicBoolean(false);
            AtomicBoolean streamFinished = new AtomicBoolean(false);
            try (InputStream in = responseBody.byteStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                Thread watchdog = Thread.ofVirtual().name("bf-bailian-sse-watchdog").start(() -> {
                    try {
                        Thread.sleep(Duration.ofSeconds(timeoutSec));
                        if (!streamFinished.get()) {
                            streamTimedOut.set(true);
                            call.cancel();
                            try {
                                in.close();
                            } catch (IOException ignored) {
                                // Best-effort unblock of stalled SSE readLine
                            }
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String trimmed = line.trim();
                        if (!trimmed.startsWith("data:")) {
                            continue;
                        }
                        String jsonPart = trimmed.substring(5).trim();
                        if (jsonPart.isEmpty() || "[DONE]".equals(jsonPart)) {
                            continue;
                        }
                        JsonNode evt;
                        try {
                            evt = objectMapper.readTree(jsonPart);
                        } catch (Exception ignored) {
                            continue;
                        }
                        String evtType = evt.path("type").asString("");
                        String role = evt.path("role").asString("");
                        if ("message".equals(evtType) && "assistant".equals(role)) {
                            String text = extractTextContent(evt.path("content"));
                            if (!text.isBlank()) {
                                if (!assistantText.isEmpty()) {
                                    assistantText.append('\n');
                                }
                                assistantText.append(text);
                                messageId = evt.path("id").asString(messageId);
                            }
                        } else if ("reasoning".equals(evtType)) {
                            String thought = extractTextContent(evt.path("content"));
                            if (!thought.isBlank()) {
                                reasoningText.append(thought);
                            }
                        } else if ("session_status".equals(evtType)) {
                            JsonNode dataNode = firstDataPayload(evt.path("content"));
                            String sessionStatus = dataNode.path("session_status").asString("").toLowerCase(Locale.ROOT);
                            if (dataNode.has("stop_reason")) {
                                stopReason = dataNode.path("stop_reason").path("type")
                                        .asString(dataNode.path("stop_reason").asString(""));
                            }
                            if (dataNode.has("turn_usage") && dataNode.path("turn_usage").isObject()) {
                                usage = objectMapper.convertValue(dataNode.path("turn_usage"), MAP_TYPE);
                            }
                            if (TERMINAL_SESSION_STATUSES.contains(sessionStatus)) {
                                break;
                            }
                        } else if ("error".equals(evtType)) {
                            String errMsg = evt.path("error").path("message").asString(evt.toString());
                            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                                    "百炼 Managed Agent 执行报错: " + errMsg);
                        }
                    }
                } catch (IOException ex) {
                    if (streamTimedOut.get()) {
                        throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                                "百炼 Managed Agent SSE 事件流读取超时（超过 " + timeoutSec + " 秒）", ex);
                    }
                    throw ex;
                } finally {
                    streamFinished.set(true);
                    watchdog.interrupt();
                }
            }
            if (streamTimedOut.get()) {
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "百炼 Managed Agent SSE 事件流读取超时（超过 " + timeoutSec + " 秒）");
            }
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            // 若已收到完整助手文本后底层因关闭流触发取消，直接放行；否则抛出上游错误
            if (assistantText.isEmpty()) {
                throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                        "读取百炼 Managed Agent 事件流失败: " + ex.getMessage(), ex);
            }
        }

        return new ManagedAgentTurnResult(
                assistantText.toString().trim(),
                reasoningText.toString().trim(),
                messageId,
                stopReason,
                usage);
    }

    private String fetchLatestAssistantMessage(String agentStudioBase, String apiKey, int timeoutSec, String sessionId) {
        String url = BridgeHttpSupport.joinUrl(agentStudioBase, "/sessions/" + sessionId + "/events");
        BridgeHttpSupport.HttpRawResult res = BridgeHttpSupport.getRaw(
                url, apiKey, Math.min(timeoutSec, 15), "application/json",
                "Bailian Managed Agent ListEvents", outboundUrlGuard);
        if (res.statusCode() < 200 || res.statusCode() >= 300 || res.body().isBlank()) {
            return "";
        }
        try {
            JsonNode data = objectMapper.readTree(res.body()).path("data");
            String latest = "";
            if (data.isArray()) {
                for (JsonNode evt : data) {
                    if ("message".equals(evt.path("type").asString(""))
                            && "assistant".equals(evt.path("role").asString(""))) {
                        String text = extractTextContent(evt.path("content"));
                        if (!text.isBlank()) {
                            latest = text;
                        }
                    }
                }
            }
            return latest;
        } catch (Exception ignored) {
            return "";
        }
    }

    private void archiveSessionQuietly(String agentStudioBase, String apiKey, String sessionId) {
        try {
            String archiveUrl = BridgeHttpSupport.joinUrl(agentStudioBase, "/sessions/" + sessionId + "/archive");
            BridgeHttpSupport.postJsonRaw(archiveUrl, apiKey, 5, "{}", "application/json",
                    "Bailian ArchiveSession", outboundUrlGuard);
        } catch (Exception ignored) {
            // 临时会话归档为尽最大努力清理，不影响主链路返回
        }
    }

    private String extractTextContent(JsonNode contentNode) {
        if (contentNode == null || !contentNode.isArray()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode item : contentNode) {
            if ("text".equals(item.path("type").asString(""))) {
                String part = item.path("text").asString("");
                if (!part.isEmpty()) {
                    sb.append(part);
                }
            }
        }
        return sb.toString();
    }

    private JsonNode firstDataPayload(JsonNode contentNode) {
        if (contentNode != null && contentNode.isArray()) {
            for (JsonNode item : contentNode) {
                if (item.has("data") && item.path("data").isObject()) {
                    return item.path("data");
                }
            }
        }
        return objectMapper.createObjectNode();
    }

    private String extractStringInput(Map<String, Object> inputs, String key) {
        if (inputs == null) {
            return "";
        }
        Object value = inputs.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private record ManagedAgentTurnResult(
            String assistantText,
            String reasoning,
            String messageId,
            String stopReason,
            Map<String, Object> usage
    ) {
    }
}
