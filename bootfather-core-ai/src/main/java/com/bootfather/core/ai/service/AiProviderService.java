package com.bootfather.core.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.ai.domain.AiProviderEntity;
import com.bootfather.core.ai.mapper.AiProviderMapper;
import com.bootfather.core.ai.seam.LlmChatProvider;
import com.bootfather.core.ai.seam.LlmCompletionRequest;
import com.bootfather.core.ai.seam.LlmCompletionResponse;
import com.bootfather.core.ai.seam.LlmMessage;
import com.bootfather.core.ai.seam.LlmProviderConfig;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 大模型提供方路由配置管理服务（负责 SM4-CBC 密文落库、脱敏展示与主备降级候选链解析）。
 */
@Service
public class AiProviderService {

    private static final Set<String> ALLOWED_PROVIDER_TYPES = Set.of(
            "OFFLINE_MOCK",
            "OPENAI_COMPATIBLE",
            "DEEPSEEK",
            "DASHSCOPE",
            "VOLCENGINE",
            "ZHIPU",
            "KIMI",
            "OLLAMA"
    );

    private final AiProviderMapper providerMapper;
    private final SecurityBaselineProperties securityProperties;
    private final ObjectProvider<List<LlmChatProvider>> chatProvidersProvider;
    private final OutboundUrlGuard outboundUrlGuard;

    public AiProviderService(AiProviderMapper providerMapper, SecurityBaselineProperties securityProperties) {
        this(providerMapper, securityProperties, null, null);
    }

    public AiProviderService(AiProviderMapper providerMapper,
                             SecurityBaselineProperties securityProperties,
                             ObjectProvider<List<LlmChatProvider>> chatProvidersProvider) {
        this(providerMapper, securityProperties, chatProvidersProvider, null);
    }

    @Autowired
    public AiProviderService(AiProviderMapper providerMapper,
                             SecurityBaselineProperties securityProperties,
                             ObjectProvider<List<LlmChatProvider>> chatProvidersProvider,
                             ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this.providerMapper = providerMapper;
        this.securityProperties = securityProperties;
        this.chatProvidersProvider = chatProvidersProvider;
        this.outboundUrlGuard = (outboundUrlGuardProvider != null)
                ? outboundUrlGuardProvider.getIfAvailable(OutboundUrlGuard::strictDefault)
                : OutboundUrlGuard.strictDefault();
    }

    public List<AiProviderView> listProviders() {
        return providerMapper.selectList(new LambdaQueryWrapper<AiProviderEntity>()
                        .orderByAsc(AiProviderEntity::getPriority, AiProviderEntity::getId))
                .stream()
                .map(this::toView)
                .toList();
    }

    /**
     * 查询当前租户已启用的轻量模型列表（供对话工作台下拉选择，不暴露任何密钥与管理字段）。
     *
     * @return 已启用模型选项列表
     */
    public List<AiModelOption> listEnabledModelOptions() {
        return providerMapper.selectList(new LambdaQueryWrapper<AiProviderEntity>()
                        .eq(AiProviderEntity::getEnabled, 1)
                        .orderByAsc(AiProviderEntity::getPriority, AiProviderEntity::getId))
                .stream()
                .map(e -> new AiModelOption(
                        e.getProviderCode(),
                        e.getProviderName(),
                        e.getProviderType(),
                        e.getDefaultModel(),
                        e.getPriority() == null ? 100 : e.getPriority()))
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public AiProviderView createProvider(SaveProviderCommand command) {
        String code = requireTrimmed(command.providerCode(), "providerCode 不能为空");
        Long dup = providerMapper.selectCount(new LambdaQueryWrapper<AiProviderEntity>()
                .eq(AiProviderEntity::getProviderCode, code));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "模型提供方编码已存在: " + code);
        }

        String normalizedType = normalizeProviderType(command.providerType());
        String trimmedBaseUrl = command.baseUrl() == null ? "" : command.baseUrl().trim();
        validateProviderBaseUrl(trimmedBaseUrl, normalizedType);

        AiProviderEntity entity = new AiProviderEntity();
        entity.setProviderCode(code);
        entity.setProviderName(requireTrimmed(command.providerName(), "providerName 不能为空"));
        entity.setProviderType(normalizedType);
        entity.setBaseUrl(trimmedBaseUrl);
        entity.setApiKeyEncrypted(encryptApiKey(command.apiKey()));
        entity.setDefaultModel(requireTrimmed(command.defaultModel(), "defaultModel 不能为空"));
        entity.setPriority(command.priority() == null ? 50 : command.priority());
        entity.setEnabled(Boolean.FALSE.equals(command.enabled()) ? 0 : 1);
        entity.setTimeoutSeconds(normalizeTimeout(command.timeoutSeconds()));
        entity.setInputPricePer1m(normalizePrice(command.inputPricePer1m()));
        entity.setOutputPricePer1m(normalizePrice(command.outputPricePer1m()));
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        providerMapper.insert(entity);
        return toView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public AiProviderView updateProvider(Long id, SaveProviderCommand command) {
        AiProviderEntity entity = providerMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "模型提供方不存在: " + id);
        }
        if (command.providerName() != null && !command.providerName().isBlank()) {
            entity.setProviderName(command.providerName().trim());
        }
        String previousType = entity.getProviderType();
        String resolvedType = (command.providerType() != null && !command.providerType().isBlank())
                ? normalizeProviderType(command.providerType()) : previousType;
        if (command.providerType() != null && !command.providerType().isBlank()) {
            entity.setProviderType(resolvedType);
        }
        String previousBaseUrl = entity.getBaseUrl();
        String currentPlainKey = decryptApiKey(entity.getApiKeyEncrypted());
        String currentMasked = maskApiKey(currentPlainKey);
        boolean hasStoredSecret = !currentPlainKey.isBlank();
        boolean clearedApiKey = command.apiKey() != null && command.apiKey().trim().isEmpty();
        boolean freshApiKeySupplied = command.apiKey() != null
                && !command.apiKey().trim().isEmpty()
                && !command.apiKey().trim().equals(currentMasked)
                && !command.apiKey().trim().equals("****");
        if (command.baseUrl() != null) {
            String nextBaseUrl = command.baseUrl().trim();
            validateProviderBaseUrl(nextBaseUrl, resolvedType);
            // 仅豁免原先明确使用 mock:// 虚拟协议的内置离线提供方，严禁按 providerType == OFFLINE_MOCK 豁免
            // （防止攻击者先切换为 OFFLINE_MOCK 保留密文密钥、再切回真实类型修改 baseUrl 窃取存量密钥）
            boolean wasMockScheme = previousBaseUrl != null
                    && previousBaseUrl.trim().toLowerCase(Locale.ROOT).startsWith("mock://");
            if (hasStoredSecret && !wasMockScheme && !freshApiKeySupplied && !clearedApiKey
                    && isOriginChanged(previousBaseUrl, nextBaseUrl)) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "变更已配置密钥的模型提供方目标主机/端口时，必须同步重新填写或清空 API Key（防止存量密钥被重定向窃取）");
            }
            entity.setBaseUrl(nextBaseUrl);
        } else if (command.providerType() != null && !command.providerType().isBlank()) {
            // 当仅从 OFFLINE_MOCK 切换为远端真实类型而未改 baseUrl 时，仍须校验存量 baseUrl 的防 SSRF 合法性
            validateProviderBaseUrl(entity.getBaseUrl(), resolvedType);
        }
        if (clearedApiKey || ("OFFLINE_MOCK".equalsIgnoreCase(resolvedType) && !freshApiKeySupplied)) {
            // 传空串显式清空已保存 API Key，或切换为 OFFLINE_MOCK 时同步剥离存量密文密钥防二段窃取
            entity.setApiKeyEncrypted("");
        } else if (freshApiKeySupplied) {
            entity.setApiKeyEncrypted(encryptApiKey(command.apiKey().trim()));
        }
        if (command.defaultModel() != null && !command.defaultModel().isBlank()) {
            entity.setDefaultModel(command.defaultModel().trim());
        }
        if (command.priority() != null) {
            entity.setPriority(command.priority());
        }
        if (command.enabled() != null) {
            entity.setEnabled(command.enabled() ? 1 : 0);
        }
        if (command.timeoutSeconds() != null) {
            entity.setTimeoutSeconds(normalizeTimeout(command.timeoutSeconds()));
        }
        if (command.inputPricePer1m() != null) {
            entity.setInputPricePer1m(normalizePrice(command.inputPricePer1m()));
        }
        if (command.outputPricePer1m() != null) {
            entity.setOutputPricePer1m(normalizePrice(command.outputPricePer1m()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        providerMapper.updateById(entity);
        return toView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteProvider(Long id) {
        AiProviderEntity entity = providerMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "模型提供方不存在: " + id);
        }
        providerMapper.deleteById(id);
    }

    /**
     * 对指定模型提供方发起极轻量连通性探测，测量真实往返延迟与健康状态（绝不泄露明文密钥）。
     *
     * @param id 模型提供方主键
     * @return 连通性探测结果（含延迟毫秒数与状态）
     */
    public ProviderConnectivityResult testConnectivity(Long id) {
        AiProviderEntity entity = providerMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "模型提供方不存在: " + id);
        }
        LlmProviderConfig baseCfg = toRuntimeConfig(entity);
        LlmProviderConfig probeCfg = new LlmProviderConfig(
                baseCfg.id(),
                baseCfg.providerCode(),
                baseCfg.providerType(),
                baseCfg.baseUrl(),
                baseCfg.apiKeyPlain(),
                baseCfg.modelName(),
                Math.min(15, baseCfg.timeoutSeconds())
        );

        List<LlmChatProvider> providers = chatProvidersProvider == null
                ? List.of() : chatProvidersProvider.getIfAvailable(List::of);
        LlmChatProvider adapter = null;
        for (LlmChatProvider candidate : providers) {
            if (candidate.supports(probeCfg.providerType())) {
                adapter = candidate;
                break;
            }
        }
        if (adapter == null) {
            return new ProviderConnectivityResult(
                    entity.getId(), entity.getProviderCode(), entity.getProviderType(), entity.getDefaultModel(),
                    false, "UNAVAILABLE", 0L, "", "未注册模型适配器类型: " + entity.getProviderType());
        }

        long startNanos = System.nanoTime();
        try {
            LlmCompletionRequest probeReq = new LlmCompletionRequest(
                    probeCfg,
                    List.of(LlmMessage.user("Health check ping. Reply with OK.")),
                    0.0,
                    16
            );
            LlmCompletionResponse resp = adapter.complete(probeReq);
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            String preview = resp == null || resp.content() == null ? "" : resp.content().trim();
            if (preview.length() > 120) {
                preview = preview.substring(0, 120);
            }
            return new ProviderConnectivityResult(
                    entity.getId(),
                    entity.getProviderCode(),
                    entity.getProviderType(),
                    resp == null ? entity.getDefaultModel() : resp.modelName(),
                    true,
                    "UP",
                    latencyMs,
                    preview,
                    "模型提供方连通性探测成功"
            );
        } catch (Exception ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            String errMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            errMsg = AiGatewayService.scrubProviderSecret(errMsg, baseCfg.apiKeyPlain());
            if (errMsg.length() > 240) {
                errMsg = errMsg.substring(0, 240);
            }
            return new ProviderConnectivityResult(
                    entity.getId(),
                    entity.getProviderCode(),
                    entity.getProviderType(),
                    entity.getDefaultModel(),
                    false,
                    "DOWN",
                    latencyMs,
                    "",
                    "模型连通性探测失败: " + errMsg
            );
        }
    }

    /**
     * 解析本次对话的候选模型提供方降级链（主选放首位，其余已启用提供方按优先级升序作为自动降级备选）。
     *
     * @param requestedProviderCode 用户指定的提供方编码（可为空，为空时按优先级自动选主）
     * @return 有序候选提供方配置列表
     */
    public List<LlmProviderConfig> resolveCandidateProviders(String requestedProviderCode) {
        List<AiProviderEntity> enabledEntities = providerMapper.selectList(new LambdaQueryWrapper<AiProviderEntity>()
                .eq(AiProviderEntity::getEnabled, 1)
                .orderByAsc(AiProviderEntity::getPriority, AiProviderEntity::getId));
        if (enabledEntities.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE, "当前租户未启用任何可用模型提供方");
        }

        List<AiProviderEntity> ordered = new ArrayList<>();
        if (requestedProviderCode != null && !requestedProviderCode.isBlank()) {
            String target = requestedProviderCode.trim();
            AiProviderEntity primary = null;
            for (AiProviderEntity item : enabledEntities) {
                if (target.equalsIgnoreCase(item.getProviderCode())) {
                    primary = item;
                    break;
                }
            }
            if (primary == null) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "指定的模型提供方不存在或未启用: " + target);
            }
            ordered.add(primary);
            for (AiProviderEntity item : enabledEntities) {
                if (!item.getId().equals(primary.getId())) {
                    ordered.add(item);
                }
            }
        } else {
            ordered.addAll(enabledEntities);
        }

        return ordered.stream().map(this::toRuntimeConfig).toList();
    }

    /**
     * 对明文 API Key 生成脱敏展示串（例如 {@code sk-****abcd}），严禁将原始密钥返回至前端或写入日志。
     *
     * @param plainKey 明文密钥
     * @return 脱敏展示串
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
        if (trimmed.startsWith("sk-")) {
            return "sk-****" + suffix;
        }
        return trimmed.substring(0, 3) + "****" + suffix;
    }

    private LlmProviderConfig toRuntimeConfig(AiProviderEntity entity) {
        return new LlmProviderConfig(
                entity.getId(),
                entity.getProviderCode(),
                entity.getProviderType(),
                entity.getBaseUrl(),
                decryptApiKey(entity.getApiKeyEncrypted()),
                entity.getDefaultModel(),
                normalizeTimeout(entity.getTimeoutSeconds())
        );
    }

    private AiProviderView toView(AiProviderEntity entity) {
        String plain = decryptApiKey(entity.getApiKeyEncrypted());
        return new AiProviderView(
                entity.getId(),
                entity.getProviderCode(),
                entity.getProviderName(),
                entity.getProviderType(),
                entity.getBaseUrl(),
                maskApiKey(plain),
                !plain.isBlank(),
                entity.getDefaultModel(),
                entity.getPriority() == null ? 50 : entity.getPriority(),
                entity.getEnabled() != null && entity.getEnabled() == 1,
                normalizeTimeout(entity.getTimeoutSeconds()),
                normalizePrice(entity.getInputPricePer1m()),
                normalizePrice(entity.getOutputPricePer1m()),
                entity.getRemark(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private BigDecimal normalizePrice(BigDecimal raw) {
        if (raw == null || raw.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return raw.setScale(4, RoundingMode.HALF_UP);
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

    private void validateProviderBaseUrl(String baseUrl, String providerType) {
        if (baseUrl == null || baseUrl.isBlank() || "OFFLINE_MOCK".equalsIgnoreCase(providerType)) {
            return;
        }
        if (baseUrl.toLowerCase(Locale.ROOT).startsWith("mock://")) {
            return;
        }
        outboundUrlGuard.validateAndParse(baseUrl, "AI 模型提供方地址");
    }

    private boolean isOriginChanged(String oldUrl, String newUrl) {
        boolean oldBlank = oldUrl == null || oldUrl.isBlank();
        boolean newBlank = newUrl == null || newUrl.isBlank();
        if (oldBlank && newBlank) {
            return false;
        }
        // 原配置为空代表使用提供方内置官方默认端点；此时修改为任意非空外部主机即属于源站变更，严禁沿用旧密钥防外泄
        if (oldBlank || newBlank) {
            return true;
        }
        try {
            URI u1 = URI.create(oldUrl.trim());
            URI u2 = URI.create(newUrl.trim());
            String s1 = u1.getScheme() == null ? "" : u1.getScheme().toLowerCase(Locale.ROOT);
            String s2 = u2.getScheme() == null ? "" : u2.getScheme().toLowerCase(Locale.ROOT);
            String h1 = u1.getHost() == null ? "" : u1.getHost().toLowerCase(Locale.ROOT);
            String h2 = u2.getHost() == null ? "" : u2.getHost().toLowerCase(Locale.ROOT);
            int p1 = u1.getPort() > 0 ? u1.getPort() : ("https".equals(s1) ? 443 : 80);
            int p2 = u2.getPort() > 0 ? u2.getPort() : ("https".equals(s2) ? 443 : 80);
            return !s1.equals(s2) || !h1.equals(h2) || p1 != p2;
        } catch (IllegalArgumentException ex) {
            return !oldUrl.trim().equals(newUrl.trim());
        }
    }

    private String normalizeProviderType(String rawType) {
        String normalized = requireTrimmed(rawType, "providerType 不能为空").toUpperCase(Locale.ROOT);
        if (!ALLOWED_PROVIDER_TYPES.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不支持的模型提供方类型: " + rawType);
        }
        return normalized;
    }

    private int normalizeTimeout(Integer timeoutSeconds) {
        if (timeoutSeconds == null || timeoutSeconds <= 0) {
            return 60;
        }
        return Math.min(300, Math.max(3, timeoutSeconds));
    }

    private String requireTrimmed(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    public record SaveProviderCommand(
            String providerCode,
            String providerName,
            String providerType,
            String baseUrl,
            String apiKey,
            String defaultModel,
            Integer priority,
            Boolean enabled,
            Integer timeoutSeconds,
            String remark,
            BigDecimal inputPricePer1m,
            BigDecimal outputPricePer1m
    ) {
        public SaveProviderCommand(String providerCode,
                                   String providerName,
                                   String providerType,
                                   String baseUrl,
                                   String apiKey,
                                   String defaultModel,
                                   Integer priority,
                                   Boolean enabled,
                                   Integer timeoutSeconds,
                                   String remark) {
            this(providerCode, providerName, providerType, baseUrl, apiKey, defaultModel,
                    priority, enabled, timeoutSeconds, remark, null, null);
        }
    }

    public record AiProviderView(
            Long id,
            String providerCode,
            String providerName,
            String providerType,
            String baseUrl,
            String apiKeyMasked,
            boolean hasApiKey,
            String defaultModel,
            int priority,
            boolean enabled,
            int timeoutSeconds,
            BigDecimal inputPricePer1m,
            BigDecimal outputPricePer1m,
            String remark,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record ProviderConnectivityResult(
            Long providerId,
            String providerCode,
            String providerType,
            String modelName,
            boolean reachable,
            String status,
            long latencyMs,
            String replyPreview,
            String message
    ) {
    }

    public record AiModelOption(
            String providerCode,
            String providerName,
            String providerType,
            String defaultModel,
            int priority
    ) {
    }
}
