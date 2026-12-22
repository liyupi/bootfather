package com.bootfather.module.aibridge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.ai.domain.AiEventLogEntity;
import com.bootfather.core.ai.guard.PiiRedactionGuard;
import com.bootfather.core.ai.mapper.AiEventLogMapper;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.trace.TraceContext;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.aibridge.config.AiBridgePluginProperties;
import com.bootfather.module.aibridge.domain.BridgeConnectorEntity;
import com.bootfather.module.aibridge.mapper.BridgeConnectorMapper;
import com.bootfather.module.aibridge.seam.BridgeConnectorConfig;
import com.bootfather.module.aibridge.seam.BridgeInvokeResult;
import com.bootfather.module.aibridge.seam.ExternalAiBridgeProvider;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 外部 AI 编排平台连接器管理与受控调用服务（Dify / RAGFlow / 阿里百炼）。
 *
 * <p>严格遵循企业安全边界：API Key 国密 SM4-CBC 加密落库并仅返回脱敏掩码；所有外发至外部编排平台的
 * {@code query} 与 {@code inputs} 均在出站前经过 {@link PiiRedactionGuard} 深度脱敏，并写入本地
 * {@code bf_ai_event_log} 不可篡改审计账本。</p>
 */
@Service
@ConditionalOnProperty(
        prefix = "bootfather.plugins.ai-bridge",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class AiBridgeService {

    private static final Set<String> ALLOWED_PLATFORM_TYPES = Set.of(
            "DIFY_WORKFLOW",
            "RAGFLOW_RETRIEVER",
            "BAILIAN_APP"
    );

    private final BridgeConnectorMapper connectorMapper;
    private final Map<String, ExternalAiBridgeProvider> providerRegistry;
    private final PiiRedactionGuard piiRedactionGuard;
    private final AiEventLogMapper aiEventLogMapper;
    private final SecurityBaselineProperties securityProperties;
    private final AiBridgePluginProperties pluginProperties;
    private final OutboundUrlGuard outboundUrlGuard;

    public AiBridgeService(BridgeConnectorMapper connectorMapper,
                           List<ExternalAiBridgeProvider> providers,
                           PiiRedactionGuard piiRedactionGuard,
                           AiEventLogMapper aiEventLogMapper,
                           SecurityBaselineProperties securityProperties,
                           AiBridgePluginProperties pluginProperties) {
        this(connectorMapper, providers, piiRedactionGuard, aiEventLogMapper,
                securityProperties, pluginProperties, OutboundUrlGuard.strictDefault());
    }

    @Autowired
    public AiBridgeService(BridgeConnectorMapper connectorMapper,
                           List<ExternalAiBridgeProvider> providers,
                           PiiRedactionGuard piiRedactionGuard,
                           AiEventLogMapper aiEventLogMapper,
                           SecurityBaselineProperties securityProperties,
                           AiBridgePluginProperties pluginProperties,
                           ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(connectorMapper, providers, piiRedactionGuard, aiEventLogMapper,
                securityProperties, pluginProperties,
                outboundUrlGuardProvider == null
                        ? OutboundUrlGuard.strictDefault()
                        : outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault));
    }

    public AiBridgeService(BridgeConnectorMapper connectorMapper,
                           List<ExternalAiBridgeProvider> providers,
                           PiiRedactionGuard piiRedactionGuard,
                           AiEventLogMapper aiEventLogMapper,
                           SecurityBaselineProperties securityProperties,
                           AiBridgePluginProperties pluginProperties,
                           OutboundUrlGuard outboundUrlGuard) {
        this.connectorMapper = connectorMapper;
        Map<String, ExternalAiBridgeProvider> index = new LinkedHashMap<>();
        if (providers != null) {
            for (ExternalAiBridgeProvider provider : providers) {
                index.put(provider.platformType().toUpperCase(Locale.ROOT), provider);
            }
        }
        this.providerRegistry = Collections.unmodifiableMap(index);
        this.piiRedactionGuard = piiRedactionGuard;
        this.aiEventLogMapper = aiEventLogMapper;
        this.securityProperties = securityProperties;
        this.pluginProperties = pluginProperties;
        this.outboundUrlGuard = outboundUrlGuard == null ? OutboundUrlGuard.strictDefault() : outboundUrlGuard;
    }

    public List<BridgeConnectorView> listConnectors() {
        return connectorMapper.selectList(new LambdaQueryWrapper<BridgeConnectorEntity>()
                        .orderByAsc(BridgeConnectorEntity::getId))
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public BridgeConnectorView createConnector(SaveConnectorCommand command) {
        String code = requireTrimmed(command.connectorCode(), "connectorCode 不能为空");
        Long dup = connectorMapper.selectCount(new LambdaQueryWrapper<BridgeConnectorEntity>()
                .eq(BridgeConnectorEntity::getConnectorCode, code));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "AI 桥接连接器编码已存在: " + code);
        }

        String endpointUrl = validateConnectorEndpointUrl(requireTrimmed(command.endpointUrl(), "endpointUrl 不能为空"));

        BridgeConnectorEntity entity = new BridgeConnectorEntity();
        entity.setConnectorCode(code);
        entity.setConnectorName(requireTrimmed(command.connectorName(), "connectorName 不能为空"));
        entity.setPlatformType(normalizePlatformType(command.platformType()));
        entity.setEndpointUrl(endpointUrl);
        entity.setApiKeyEncrypted(encryptApiKey(command.apiKey()));
        entity.setAppId(command.appId() == null ? "" : command.appId().trim());
        entity.setEnabled(Boolean.FALSE.equals(command.enabled()) ? 0 : 1);
        entity.setTimeoutSeconds(normalizeTimeout(command.timeoutSeconds()));
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        connectorMapper.insert(entity);
        return toView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public BridgeConnectorView updateConnector(Long id, SaveConnectorCommand command) {
        BridgeConnectorEntity entity = connectorMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "AI 桥接连接器不存在: " + id);
        }
        if (command.connectorName() != null && !command.connectorName().isBlank()) {
            entity.setConnectorName(command.connectorName().trim());
        }
        if (command.platformType() != null && !command.platformType().isBlank()) {
            entity.setPlatformType(normalizePlatformType(command.platformType()));
        }
        String previousUrl = entity.getEndpointUrl();
        boolean hasStoredSecret = entity.getApiKeyEncrypted() != null && !entity.getApiKeyEncrypted().isBlank();
        boolean freshApiKeySupplied = command.apiKey() != null
                && !command.apiKey().isBlank()
                && !command.apiKey().contains("****");
        if (command.endpointUrl() != null && !command.endpointUrl().isBlank()) {
            String nextUrl = validateConnectorEndpointUrl(command.endpointUrl().trim());
            boolean wasMock = previousUrl != null && previousUrl.trim().toLowerCase(Locale.ROOT).startsWith("mock://");
            if (hasStoredSecret && !wasMock && !freshApiKeySupplied && isOriginChanged(previousUrl, nextUrl)) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "变更已配置密钥的连接器目标主机/端口时，必须同步重新填写 API Key（防止存量密钥被重定向窃取）");
            }
            entity.setEndpointUrl(nextUrl);
        }
        if (freshApiKeySupplied) {
            entity.setApiKeyEncrypted(encryptApiKey(command.apiKey()));
        } else if (command.apiKey() != null && command.apiKey().isBlank()) {
            entity.setApiKeyEncrypted("");
        }
        if (command.appId() != null) {
            entity.setAppId(command.appId().trim());
        }
        if (command.enabled() != null) {
            entity.setEnabled(command.enabled() ? 1 : 0);
        }
        if (command.timeoutSeconds() != null) {
            entity.setTimeoutSeconds(normalizeTimeout(command.timeoutSeconds()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        connectorMapper.updateById(entity);
        return toView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteConnector(Long id) {
        BridgeConnectorEntity entity = connectorMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "AI 桥接连接器不存在: " + id);
        }
        connectorMapper.deleteById(id);
    }

    /**
     * 受控调用外部 Dify / RAGFlow / 百炼连接器（强制前置 PII 脱敏 + 本地不可篡改事件流审计）。
     *
     * @param id      连接器主键
     * @param command 调用请求
     * @return 标准化调用结果（包含脱敏计数与审计事件 ID）
     */
    public BridgeInvokeResponse invokeConnector(Long id, BridgeInvokeCommand command) {
        if (command == null || command.query() == null || command.query().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "query 查询内容不能为空");
        }
        BridgeConnectorEntity entity = connectorMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "AI 桥接连接器不存在: " + id);
        }
        if (entity.getEnabled() == null || entity.getEnabled() != 1) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "AI 桥接连接器当前未启用: " + entity.getConnectorCode());
        }

        String platformType = entity.getPlatformType().toUpperCase(Locale.ROOT);
        ExternalAiBridgeProvider provider = providerRegistry.get(platformType);
        if (provider == null) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "未注册对应的外部 AI 桥接适配器: " + platformType);
        }
        validateConnectorEndpointUrl(entity.getEndpointUrl());

        // WHY: Enterprise PII must be scrubbed from both primary query and arbitrary input map values
        // BEFORE crossing the network boundary to external Dify / RAGFlow / Bailian services.
        AtomicInteger totalPiiCount = new AtomicInteger(0);
        PiiRedactionGuard.RedactionResult queryRedacted = piiRedactionGuard.redactText(command.query());
        totalPiiCount.addAndGet(queryRedacted.redactedCount());
        Map<String, Object> sanitizedInputs = sanitizeInputMap(command.inputs(), totalPiiCount);

        BridgeConnectorConfig runtimeConfig = new BridgeConnectorConfig(
                entity.getId(),
                entity.getConnectorCode(),
                entity.getConnectorName(),
                platformType,
                entity.getEndpointUrl(),
                decryptApiKey(entity.getApiKeyEncrypted()),
                entity.getAppId() == null ? "" : entity.getAppId(),
                normalizeTimeout(entity.getTimeoutSeconds())
        );

        String traceId = currentOrNewTraceId();
        long startNanos = System.nanoTime();
        try {
            BridgeInvokeResult result = provider.invoke(runtimeConfig, queryRedacted.text(), sanitizedInputs);
            Long eventLogId = recordAuditEvent(
                    entity, queryRedacted.text(), result.outputText(), totalPiiCount.get(),
                    result.latencyMs(), "SUCCESS", "", traceId);
            return new BridgeInvokeResponse(
                    entity.getId(),
                    entity.getConnectorCode(),
                    platformType,
                    queryRedacted.text(),
                    totalPiiCount.get(),
                    result.outputText(),
                    result.rawOutputs(),
                    result.externalRunId(),
                    result.latencyMs(),
                    result.simulated(),
                    eventLogId,
                    traceId
            );
        } catch (Exception ex) {
            long elapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            String rawErr = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            String errMsg = scrubSecret(rawErr, runtimeConfig.decryptedApiKey());
            recordAuditEvent(entity, queryRedacted.text(), "", totalPiiCount.get(), elapsedMs, "FAILED", errMsg, traceId);
            if (ex instanceof BootFatherException bfe) {
                if (!errMsg.equals(rawErr)) {
                    throw new BootFatherException(bfe.getErrorCode(), errMsg);
                }
                throw bfe;
            }
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "外部 AI 平台桥接调用失败: " + errMsg, ex);
        }
    }

    private static String scrubSecret(String message, String apiKey) {
        if (message == null || message.isEmpty() || apiKey == null || apiKey.isBlank()) {
            return message == null ? "" : message;
        }
        String trimmed = apiKey.trim();
        String scrubbed = message;
        if (trimmed.length() >= 4) {
            scrubbed = scrubbed.replace(trimmed, "****");
            if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
                String bare = trimmed.substring(7).trim();
                if (bare.length() >= 4) {
                    scrubbed = scrubbed.replace(bare, "****");
                }
            }
        }
        return scrubbed;
    }

    /**
     * 对明文 API Key 生成脱敏展示串，杜绝密钥原文泄露至前端或日志。
     *
     * @param plainKey 明文密钥
     * @return 脱敏掩码串
     */
    public static String maskApiKey(String plainKey) {
        if (plainKey == null || plainKey.isBlank()) {
            return "";
        }
        String trimmed = plainKey.trim();
        if (trimmed.length() <= 8) {
            return "****";
        }
        String suffix = trimmed.substring(trimmed.length() - 4);
        int dashIdx = trimmed.indexOf('-');
        if (dashIdx > 0 && dashIdx <= 6) {
            return trimmed.substring(0, dashIdx + 1) + "****" + suffix;
        }
        return trimmed.substring(0, 3) + "****" + suffix;
    }

    @SuppressWarnings("unchecked")
    private Object sanitizeValue(Object value, AtomicInteger counter) {
        if (value == null) {
            return null;
        }
        if (value instanceof String str) {
            PiiRedactionGuard.RedactionResult res = piiRedactionGuard.redactText(str);
            counter.addAndGet(res.redactedCount());
            return res.text();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sanitized = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null) {
                    PiiRedactionGuard.RedactionResult keyRes = piiRedactionGuard.redactText(entry.getKey().toString());
                    counter.addAndGet(keyRes.redactedCount());
                    sanitized.put(keyRes.text(), sanitizeValue(entry.getValue(), counter));
                }
            }
            return sanitized;
        }
        if (value instanceof List<?> list) {
            List<Object> sanitizedList = new ArrayList<>(list.size());
            for (Object item : list) {
                sanitizedList.add(sanitizeValue(item, counter));
            }
            return sanitizedList;
        }
        return value;
    }

    private Map<String, Object> sanitizeInputMap(Map<String, Object> rawInputs, AtomicInteger counter) {
        if (rawInputs == null || rawInputs.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : rawInputs.entrySet()) {
            PiiRedactionGuard.RedactionResult keyRes = piiRedactionGuard.redactText(entry.getKey());
            counter.addAndGet(keyRes.redactedCount());
            result.put(keyRes.text(), sanitizeValue(entry.getValue(), counter));
        }
        return result;
    }

    private Long recordAuditEvent(BridgeConnectorEntity connector,
                                  String sanitizedQuery,
                                  String outputText,
                                  int piiRedactedCount,
                                  long latencyMs,
                                  String status,
                                  String errorMessage,
                                  String traceId) {
        AuthSubject subject = AuthContextHelper.currentSubject().orElse(null);
        long tenantId = resolveTenantId(subject);
        long userId = subject == null || subject.userId() == null ? 0L : subject.userId();
        String username = subject == null || subject.username() == null ? "system" : subject.username();
        long departmentId = subject == null || subject.departmentId() == null ? 0L : subject.departmentId();

        int promptTokens = estimateTokens(sanitizedQuery);
        int completionTokens = "SUCCESS".equals(status) ? estimateTokens(outputText) : 0;

        String piiSummary = piiRedactedCount > 0
                ? "PII_REDACTION:REDACTED(" + piiRedactedCount + ")"
                : "PII_REDACTION:CLEAN";

        AiEventLogEntity event = new AiEventLogEntity();
        event.setTenantId(tenantId);
        event.setTraceId(traceId);
        event.setConversationId(null);
        event.setUserId(userId);
        event.setUsername(username);
        event.setDepartmentId(departmentId);
        event.setProviderCode("bridge:" + connector.getConnectorCode());
        String modelLabel = connector.getPlatformType()
                + (connector.getAppId() != null && !connector.getAppId().isBlank() ? ":" + connector.getAppId() : "");
        event.setModelName(truncate(modelLabel, 128));
        event.setSanitizedInput(sanitizedQuery);
        event.setModelOutput(outputText == null ? "" : outputText);
        event.setGuardSummary(truncate("AI_BRIDGE:" + connector.getPlatformType() + ";" + piiSummary, 500));
        event.setPiiRedactedCount(piiRedactedCount);
        event.setPromptTokens(promptTokens);
        event.setCompletionTokens(completionTokens);
        event.setTotalTokens(promptTokens + completionTokens);
        event.setLatencyMs(latencyMs);
        event.setStatus(status);
        event.setErrorMessage(truncate(errorMessage, 1000));
        event.setFallbackUsed(0);
        event.setCreatedAt(LocalDateTime.now());
        aiEventLogMapper.insert(event);
        return event.getId();
    }

    private String validateConnectorEndpointUrl(String endpointUrl) {
        String trimmed = requireTrimmed(endpointUrl, "endpointUrl 不能为空");
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("mock://")) {
            return trimmed;
        }
        outboundUrlGuard.validateAndParse(trimmed, "AI Bridge 连接器");
        return trimmed;
    }

    private boolean isOriginChanged(String oldUrl, String newUrl) {
        String oldOrigin = normalizedOrigin(oldUrl);
        String newOrigin = normalizedOrigin(newUrl);
        return !oldOrigin.equals(newOrigin);
    }

    private String normalizedOrigin(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        try {
            java.net.URI uri = java.net.URI.create(rawUrl.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (port <= 0) {
                port = "https".equals(scheme) ? 443 : ("http".equals(scheme) ? 80 : -1);
            }
            return scheme + "://" + host + ":" + port;
        } catch (IllegalArgumentException ex) {
            return rawUrl.trim();
        }
    }

    private BridgeConnectorView toView(BridgeConnectorEntity entity) {
        boolean hasStored = entity.getApiKeyEncrypted() != null && !entity.getApiKeyEncrypted().isBlank();
        String masked = "";
        if (hasStored) {
            try {
                String plain = decryptApiKey(entity.getApiKeyEncrypted());
                masked = maskApiKey(plain);
            } catch (RuntimeException ex) {
                masked = "****(key-rotated)";
            }
        }
        return new BridgeConnectorView(
                entity.getId(),
                entity.getConnectorCode(),
                entity.getConnectorName(),
                entity.getPlatformType(),
                entity.getEndpointUrl(),
                masked,
                hasStored,
                entity.getAppId(),
                true,
                entity.getEnabled() != null && entity.getEnabled() == 1,
                normalizeTimeout(entity.getTimeoutSeconds()),
                entity.getRemark(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private String encryptApiKey(String plainKey) {
        if (plainKey == null || plainKey.isBlank()) {
            return "";
        }
        return SmCryptoToolkit.sm4EncryptCbc(plainKey.trim(), securityProperties.getFieldSm4Key());
    }

    private String decryptApiKey(String encrypted) {
        if (encrypted == null || encrypted.isBlank()) {
            return "";
        }
        return SmCryptoToolkit.sm4DecryptCbc(encrypted, securityProperties.getFieldSm4Key());
    }

    private String normalizePlatformType(String rawType) {
        String normalized = requireTrimmed(rawType, "platformType 不能为空").toUpperCase(Locale.ROOT);
        if (!ALLOWED_PLATFORM_TYPES.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的外部 AI 平台类型: " + rawType + "（仅支持 DIFY_WORKFLOW / RAGFLOW_RETRIEVER / BAILIAN_APP）");
        }
        return normalized;
    }

    private int normalizeTimeout(Integer timeoutSeconds) {
        int fallback = pluginProperties == null ? 30 : pluginProperties.getDefaultTimeoutSeconds();
        if (timeoutSeconds == null || timeoutSeconds <= 0) {
            return Math.min(180, Math.max(2, fallback));
        }
        return Math.min(180, Math.max(2, timeoutSeconds));
    }

    private String requireTrimmed(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    private long resolveTenantId(AuthSubject subject) {
        Long explicit = TenantContext.getExplicitTenantId();
        if (explicit != null) {
            return explicit;
        }
        return subject == null || subject.tenantId() == null ? 0L : subject.tenantId();
    }

    private String currentOrNewTraceId() {
        String existing = TraceContext.currentTraceId();
        return (existing != null && !existing.isBlank()) ? existing : TraceContext.generateTraceId();
    }

    private int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return Math.max(1, (text.length() + 1) / 2);
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    public record SaveConnectorCommand(
            String connectorCode,
            String connectorName,
            String platformType,
            String endpointUrl,
            String apiKey,
            String appId,
            Boolean enabled,
            Integer timeoutSeconds,
            String remark,
            Boolean piiMaskingEnabled
    ) {
        public SaveConnectorCommand(String connectorCode,
                                    String connectorName,
                                    String platformType,
                                    String endpointUrl,
                                    String apiKey,
                                    String appId,
                                    Boolean enabled,
                                    Integer timeoutSeconds,
                                    String remark) {
            this(connectorCode, connectorName, platformType, endpointUrl, apiKey, appId,
                    enabled, timeoutSeconds, remark, Boolean.TRUE);
        }
    }

    public record BridgeInvokeCommand(
            String query,
            Map<String, Object> inputs
    ) {
    }

    public record BridgeConnectorView(
            Long id,
            String connectorCode,
            String connectorName,
            String platformType,
            String endpointUrl,
            String apiKeyMasked,
            boolean hasApiKey,
            String appId,
            boolean piiMaskingEnabled,
            boolean enabled,
            int timeoutSeconds,
            String remark,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record BridgeInvokeResponse(
            Long connectorId,
            String connectorCode,
            String platformType,
            String sanitizedQuery,
            int piiRedactedCount,
            String outputText,
            Map<String, Object> rawOutputs,
            String externalRunId,
            long latencyMs,
            boolean simulated,
            Long eventLogId,
            String traceId
    ) {
    }
}
