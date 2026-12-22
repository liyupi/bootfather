package com.bootfather.module.social.service;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.DistributedLockService;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.social.bot.EnterpriseBotNotifier;
import com.bootfather.module.social.config.SocialSsoPluginProperties;
import com.bootfather.module.social.domain.SocialBindingEntity;
import com.bootfather.module.social.mapper.SocialBindingMapper;
import com.bootfather.module.social.seam.SocialAuthProvider;
import com.bootfather.module.social.seam.SocialIdentityProfile;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 社交 SSO 账号绑定管理与企业群机器人通知编排服务（微信 / 企微 / 钉钉 / 飞书）。
 */
@Service
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class SocialSsoService {

    private static final Set<String> BOT_CAPABLE_PROVIDERS = Set.of("WECOM", "DINGTALK", "FEISHU");
    private static final long TEMP_BIND_TTL_SECONDS = 600L;
    private static final long OAUTH_STATE_TTL_SECONDS = 600L;
    private static final String BIND_TICKET_CACHE_PREFIX = "social:bind-ticket:";
    private static final String OAUTH_STATE_CACHE_PREFIX = "social:oauth-state:";

    private final SocialBindingMapper bindingMapper;
    private final Map<String, SocialAuthProvider> providerRegistry;
    private final EnterpriseBotNotifier botNotifier;
    private final SocialSsoPluginProperties properties;
    private final ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider;
    private final ObjectProvider<AuthService> authServiceProvider;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;
    private final ObjectProvider<MultiLevelCacheService> cacheServiceProvider;
    private final ObjectProvider<DistributedLockService> lockServiceProvider;
    private final ObjectProvider<TransactionTemplate> transactionTemplateProvider;
    private final Map<String, PendingBindTicket> pendingBindTickets = new ConcurrentHashMap<>();
    private final Map<String, OAuthStateRecord> oauthStateStore = new ConcurrentHashMap<>();

    public SocialSsoService(SocialBindingMapper bindingMapper,
                            List<SocialAuthProvider> providers,
                            EnterpriseBotNotifier botNotifier,
                            SocialSsoPluginProperties properties) {
        this(bindingMapper, providers, botNotifier, properties, null, null, null, null, null, null);
    }

    public SocialSsoService(SocialBindingMapper bindingMapper,
                            List<SocialAuthProvider> providers,
                            EnterpriseBotNotifier botNotifier,
                            SocialSsoPluginProperties properties,
                            ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider) {
        this(bindingMapper, providers, botNotifier, properties, identityDirectoryProvider, null, null, null, null, null);
    }

    public SocialSsoService(SocialBindingMapper bindingMapper,
                            List<SocialAuthProvider> providers,
                            EnterpriseBotNotifier botNotifier,
                            SocialSsoPluginProperties properties,
                            ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider,
                            ObjectProvider<AuthService> authServiceProvider,
                            ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                            ObjectProvider<MultiLevelCacheService> cacheServiceProvider) {
        this(bindingMapper, providers, botNotifier, properties, identityDirectoryProvider,
                authServiceProvider, tenantLifecycleProvider, cacheServiceProvider, null, null);
    }

    public SocialSsoService(SocialBindingMapper bindingMapper,
                            List<SocialAuthProvider> providers,
                            EnterpriseBotNotifier botNotifier,
                            SocialSsoPluginProperties properties,
                            ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider,
                            ObjectProvider<AuthService> authServiceProvider,
                            ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                            ObjectProvider<MultiLevelCacheService> cacheServiceProvider,
                            ObjectProvider<DistributedLockService> lockServiceProvider) {
        this(bindingMapper, providers, botNotifier, properties, identityDirectoryProvider,
                authServiceProvider, tenantLifecycleProvider, cacheServiceProvider, lockServiceProvider, null);
    }

    @Autowired
    public SocialSsoService(SocialBindingMapper bindingMapper,
                            List<SocialAuthProvider> providers,
                            EnterpriseBotNotifier botNotifier,
                            SocialSsoPluginProperties properties,
                            ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider,
                            ObjectProvider<AuthService> authServiceProvider,
                            ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                            ObjectProvider<MultiLevelCacheService> cacheServiceProvider,
                            ObjectProvider<DistributedLockService> lockServiceProvider,
                            ObjectProvider<TransactionTemplate> transactionTemplateProvider) {
        this.bindingMapper = bindingMapper;
        Map<String, SocialAuthProvider> index = new LinkedHashMap<>();
        if (providers != null) {
            for (SocialAuthProvider provider : providers) {
                index.put(provider.providerCode().toUpperCase(Locale.ROOT), provider);
            }
        }
        this.providerRegistry = Collections.unmodifiableMap(index);
        this.botNotifier = botNotifier;
        this.properties = properties;
        this.identityDirectoryProvider = identityDirectoryProvider;
        this.authServiceProvider = authServiceProvider;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
        this.cacheServiceProvider = cacheServiceProvider;
        this.lockServiceProvider = lockServiceProvider;
        this.transactionTemplateProvider = transactionTemplateProvider;
    }

    public List<SocialProviderView> listProviders() {
        boolean pluginEnabled = properties == null || properties.isEnabled();
        return providerRegistry.values().stream()
                .map(p -> new SocialProviderView(
                        p.providerCode(),
                        p.displayName(),
                        pluginEnabled,
                        BOT_CAPABLE_PROVIDERS.contains(p.providerCode().toUpperCase(Locale.ROOT))))
                .toList();
    }

    public List<SocialBindingView> listBindings(Long userIdFilter) {
        LambdaQueryWrapper<SocialBindingEntity> wrapper = new LambdaQueryWrapper<>();
        Long effectiveUserFilter = userIdFilter;
        Optional<AuthSubject> currentOpt = AuthContextHelper.currentSubject();
        if (currentOpt.isPresent()) {
            AuthSubject subject = currentOpt.get();
            boolean canViewAllTenantBindings = subject.isPlatformSuperAdmin()
                    || (subject.roles() != null && subject.roles().stream()
                    .anyMatch(r -> "TENANT_ADMIN".equalsIgnoreCase(r)))
                    || (subject.permissions() != null && subject.permissions().contains("iam:user:read"));
            if (!canViewAllTenantBindings) {
                // 普通用户仅可查看自身社交账号绑定，防止越权枚举同租户他人 openId 与群机器人配置
                effectiveUserFilter = subject.userId();
            }
        }
        if (effectiveUserFilter != null) {
            wrapper.eq(SocialBindingEntity::getUserId, effectiveUserFilter);
        }
        wrapper.orderByDesc(SocialBindingEntity::getUpdatedAt, SocialBindingEntity::getId);
        return bindingMapper.selectList(wrapper).stream()
                .map(this::toView)
                .toList();
    }

    /**
     * 为指定社交渠道生成 OAuth2 / SSO 授权跳转链接。
     *
     * @param command 授权链接构建请求
     * @return 授权跳转地址与防 CSRF state
     */
    public AuthorizeUrlView buildAuthorizeUrl(AuthorizeUrlCommand command) {
        if (command == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        SocialAuthProvider provider = requireProvider(command.providerCode());
        boolean serverGeneratedState = command.state() == null || command.state().isBlank();
        String state = serverGeneratedState
                ? "bf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16)
                : command.state().trim();
        String redirectUri = (command.redirectUri() == null || command.redirectUri().isBlank())
                ? properties.getDefaultRedirectUri()
                : command.redirectUri().trim();
        validateRedirectUri(redirectUri);
        // 仅将服务端随机生成的 state 写入公开登录 CSRF 校验池，杜绝客户端传入可预测自定义 state 实施固定攻击
        if (serverGeneratedState) {
            storeOAuthState(state, provider.providerCode(), redirectUri);
        }
        String authorizeUrl = provider.buildAuthorizeUrl(state, redirectUri);
        return new AuthorizeUrlView(provider.providerCode(), provider.displayName(), state, redirectUri, authorizeUrl);
    }

    /**
     * 模拟或执行 OAuth2 授权码回调并完成用户第三方账号绑定（同用户同渠道自动幂等更新）。
     *
     * @param command 回调绑定命令
     * @return 最新绑定视图
     */
    public SocialBindingView simulateCallbackAndBind(CallbackSimulateCommand command) {
        if (command == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "回调绑定请求不能为空");
        }
        SocialAuthProvider provider = requireProvider(command.providerCode());
        String authCode = (command.authCode() == null || command.authCode().isBlank())
                ? "sim_code_" + UUID.randomUUID().toString().substring(0, 8)
                : command.authCode().trim();

        Optional<AuthSubject> currentOpt = AuthContextHelper.currentSubject();
        Long userId = command.userId();
        if (userId == null) {
            userId = currentOpt.map(AuthSubject::userId).orElse(0L);
        }
        if (userId <= 0L) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "无法解析绑定目标用户 ID");
        }
        long currentTenant = TenantContext.getTenantId() == null ? 0L : TenantContext.getTenantId();
        boolean bindingForOther = currentOpt.isPresent() && !userId.equals(currentOpt.get().userId());
        if (bindingForOther) {
            AuthSubject operator = currentOpt.get();
            boolean canBindOthers = operator.isPlatformSuperAdmin()
                    || (operator.roles() != null && operator.roles().stream()
                    .anyMatch(r -> "TENANT_ADMIN".equalsIgnoreCase(r)))
                    || (operator.permissions() != null && operator.permissions().contains("iam:user:write"));
            if (!canBindOthers) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止替其他用户绑定第三方社交账号");
            }
        }
        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory != null) {
            final Long targetUid = userId;
            IdentityDirectorySeam.UserCredential targetCred = directory.findUserById(targetUid)
                    .orElseThrow(() -> new BootFatherException(StandardErrorCode.BAD_REQUEST,
                            "绑定目标用户不存在: " + targetUid));
            long targetTenant = targetCred.tenantId() == null ? 0L : targetCred.tenantId();
            if (targetTenant != currentTenant) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止跨租户为其他租户账号绑定第三方社交身份");
            }
            if (currentOpt.isPresent() && !currentOpt.get().isPlatformSuperAdmin()) {
                List<String> targetRoles = directory.loadRoleCodes(targetUid);
                if (targetRoles != null && targetRoles.stream().anyMatch(r -> "SUPER_ADMIN".equalsIgnoreCase(r))) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止非平台超级管理员替 SUPER_ADMIN 账号绑定第三方社交身份");
                }
            }
        }

        if (command.redirectUri() != null && !command.redirectUri().isBlank()) {
            validateRedirectUri(command.redirectUri());
        }
        SocialIdentityProfile profile = provider.exchangeCodeForAdminBinding(
                authCode, command.externalNickname(), command.redirectUri());
        return upsertBinding(userId, provider.providerCode(), profile, command.botWebhookUrl());
    }

    /**
     * 使用公开社交登录返回的临时绑定票据将第三方账号绑定至当前登录用户（一次性消费，防重放）。
     *
     * @param subject       当前已登录认证主体
     * @param tempBindToken 一次性临时绑定票据
     * @return 最新绑定视图
     */
    public SocialBindingView completeBindFromTicket(AuthSubject subject, String tempBindToken) {
        if (subject == null || subject.userId() == null || subject.userId() <= 0L) {
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED, "请先登录后再完成社交账号绑定");
        }
        if (tempBindToken == null || tempBindToken.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "临时绑定票据 tempBindToken 不能为空");
        }
        PendingBindTicket ticket = consumeBindTicket(tempBindToken.trim());
        if (ticket == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "临时绑定票据无效或已过期，请重新发起社交授权登录");
        }
        SocialIdentityProfile profile = new SocialIdentityProfile(
                ticket.providerCode(),
                ticket.openId(),
                ticket.unionId(),
                ticket.externalNickname(),
                false
        );
        return upsertBinding(subject.userId(), ticket.providerCode(), profile, null);
    }

    private SocialBindingView upsertBinding(Long userId,
                                            String providerCode,
                                            SocialIdentityProfile profile,
                                            String botWebhookUrl) {
        // 先获取分布式锁再开启数据库事务，确保前一个事务提交后再释放锁，杜绝同 (providerCode, openId) 并发双绑
        DistributedLockService lockService = lockServiceProvider == null ? null : lockServiceProvider.getIfAvailable();
        if (lockService != null) {
            return lockService.executeWithLock("social:bind:" + providerCode + ":" + profile.openId(),
                    () -> executeInTransaction(() -> doUpsertBinding(userId, providerCode, profile, botWebhookUrl)));
        }
        return executeInTransaction(() -> doUpsertBinding(userId, providerCode, profile, botWebhookUrl));
    }

    private <T> T executeInTransaction(java.util.function.Supplier<T> action) {
        TransactionTemplate txTemplate = transactionTemplateProvider == null
                ? null : transactionTemplateProvider.getIfAvailable();
        if (txTemplate == null) {
            return action.get();
        }
        return txTemplate.execute(status -> action.get());
    }

    private SocialBindingView doUpsertBinding(Long userId,
                                              String providerCode,
                                              SocialIdentityProfile profile,
                                              String botWebhookUrl) {
        SocialBindingEntity occupied = bindingMapper.selectOne(new LambdaQueryWrapper<SocialBindingEntity>()
                .eq(SocialBindingEntity::getProviderCode, providerCode)
                .eq(SocialBindingEntity::getOpenId, profile.openId())
                .eq(SocialBindingEntity::getStatus, "BOUND")
                .last("LIMIT 1"));
        if (occupied != null && !userId.equals(occupied.getUserId())) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "该第三方社交账号已被其他系统用户绑定");
        }
        List<SocialBindingEntity> existingList = bindingMapper.selectList(new LambdaQueryWrapper<SocialBindingEntity>()
                .eq(SocialBindingEntity::getUserId, userId)
                .eq(SocialBindingEntity::getProviderCode, providerCode)
                .orderByDesc(SocialBindingEntity::getId));
        SocialBindingEntity existing = (existingList != null && !existingList.isEmpty()) ? existingList.get(0) : null;

        if (existing != null) {
            existing.setOpenId(profile.openId());
            existing.setUnionId(profile.unionId());
            existing.setExternalNickname(profile.externalNickname());
            if (botWebhookUrl != null) {
                existing.setBotWebhookUrl(botWebhookUrl.trim());
            }
            existing.setStatus("BOUND");
            bindingMapper.updateById(existing);
            return toView(existing);
        }

        SocialBindingEntity entity = new SocialBindingEntity();
        entity.setUserId(userId);
        entity.setProviderCode(providerCode);
        entity.setOpenId(profile.openId());
        entity.setUnionId(profile.unionId());
        entity.setExternalNickname(profile.externalNickname());
        entity.setBotWebhookUrl(botWebhookUrl == null ? "" : botWebhookUrl.trim());
        entity.setStatus("BOUND");
        bindingMapper.insert(entity);
        return toView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteBinding(Long id) {
        SocialBindingEntity entity = bindingMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "社交绑定记录不存在: " + id);
        }
        Optional<AuthSubject> currentOpt = AuthContextHelper.currentSubject();
        if (currentOpt.isPresent()) {
            AuthSubject operator = currentOpt.get();
            boolean deletingOther = entity.getUserId() != null && !entity.getUserId().equals(operator.userId());
            if (deletingOther) {
                boolean canManageOthers = operator.isPlatformSuperAdmin()
                        || (operator.roles() != null && operator.roles().stream()
                        .anyMatch(r -> "TENANT_ADMIN".equalsIgnoreCase(r)))
                        || (operator.permissions() != null && operator.permissions().contains("iam:user:write"));
                if (!canManageOthers) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止解绑或删除其他用户的第三方社交绑定记录");
                }
                IdentityDirectorySeam directory = identityDirectoryProvider == null
                        ? null : identityDirectoryProvider.getIfAvailable();
                if (directory != null && !operator.isPlatformSuperAdmin()) {
                    List<String> targetRoles = directory.loadRoleCodes(entity.getUserId());
                    if (targetRoles != null && targetRoles.stream()
                            .anyMatch(r -> "SUPER_ADMIN".equalsIgnoreCase(r))) {
                        throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                                "禁止非平台超级管理员解绑或删除 SUPER_ADMIN 的社交绑定记录");
                    }
                }
            }
        }
        bindingMapper.deleteById(id);
    }

    /**
     * 通过企业微信 / 钉钉 / 飞书群机器人发送 Markdown 通知卡片。
     *
     * @param command 机器人通知请求（支持直接传 {@code webhookUrl} 或引用 {@code bindingId}）
     * @return 推送结果回执
     */
    public EnterpriseBotNotifier.BotNotifyResult notifyBot(BotNotifyCommand command) {
        if (command == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "机器人通知请求不能为空");
        }
        String channelCode = command.channelCode();
        String webhookUrl = command.webhookUrl();
        if ((webhookUrl == null || webhookUrl.isBlank()) && command.bindingId() != null) {
            SocialBindingEntity binding = bindingMapper.selectById(command.bindingId());
            if (binding == null) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND,
                        "指定的社交绑定记录不存在: " + command.bindingId());
            }
            // 防水平越权 IDOR 与机器人 Webhook 凭据盗用：仅绑定本人或管理员可引用该 bindingId 触发推送
            Optional<AuthSubject> currentOpt = AuthContextHelper.currentSubject();
            if (currentOpt.isPresent()) {
                AuthSubject caller = currentOpt.get();
                boolean isOwner = caller.userId() != null && caller.userId().equals(binding.getUserId());
                boolean canUseOthers = caller.isPlatformSuperAdmin()
                        || (caller.roles() != null && caller.roles().stream()
                        .anyMatch(r -> "TENANT_ADMIN".equalsIgnoreCase(r)))
                        || (caller.permissions() != null && caller.permissions().contains("iam:user:write"));
                if (!isOwner && !canUseOthers) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止越权调用其他用户绑定的企业群机器人 Webhook");
                }
            }
            webhookUrl = binding.getBotWebhookUrl();
            if (channelCode == null || channelCode.isBlank()) {
                channelCode = binding.getProviderCode();
            }
        }
        return botNotifier.sendMarkdownCard(channelCode, webhookUrl, command.title(), command.markdownContent());
    }

    /**
     * 公开 OAuth2 / 社交 SSO 登录流程：校验授权码并换取外部身份档案，若已存在绑定关系则直接签发真实
     * Sa-Token 会话并写入登录审计；若尚未绑定，则签发一次性临时绑定令牌并返回 {@code UNBOUND} 状态引导前端绑定。
     *
     * @param command   公开社交登录命令
     * @param clientIp  客户端 IP
     * @param userAgent 客户端 User-Agent
     * @return 登录结果（{@code AUTHENTICATED} 含 AccessToken，或 {@code UNBOUND} 含临时绑定票据）
     */
    public SocialLoginView publicSocialLogin(PublicSocialLoginCommand command, String clientIp, String userAgent) {
        if (command == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "社交登录请求体不能为空");
        }
        if (command.authCode() == null || command.authCode().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "OAuth2 授权码 authCode 不能为空");
        }
        SocialAuthProvider provider = requireProvider(command.providerCode());
        if (command.redirectUri() != null && !command.redirectUri().isBlank()) {
            validateRedirectUri(command.redirectUri().trim());
        }
        boolean hasExplicitState = command.state() != null && !command.state().isBlank();
        // 非仿真生产模式下，必须在向上游换取授权码前先拦截缺失 state，防止消耗合法授权码或引发登录 CSRF
        if (!hasExplicitState && !properties.isAllowSimulation()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "真实 OAuth2 回调登录必须携带有效的防 CSRF state 令牌");
        }
        OAuthStateRecord stateRecord = hasExplicitState
                ? verifyAndConsumeOAuthState(command.state().trim(), provider.providerCode())
                : null;
        if (stateRecord != null
                && command.redirectUri() != null && !command.redirectUri().isBlank()
                && stateRecord.redirectUri() != null && !stateRecord.redirectUri().isBlank()
                && !command.redirectUri().trim().equals(stateRecord.redirectUri().trim())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "OAuth2 回调 redirectUri 与授权发起时记录不一致，疑似劫持攻击已拦截");
        }
        String effectiveRedirectUri = (stateRecord != null
                && stateRecord.redirectUri() != null && !stateRecord.redirectUri().isBlank())
                ? stateRecord.redirectUri().trim()
                : command.redirectUri();
        SocialIdentityProfile profile = provider.exchangeCode(
                command.authCode().trim(), command.externalNickname(), effectiveRedirectUri);
        // 纵深防御：真实公网 OAuth2 登录强制校验一次性防 CSRF state，杜绝登录 CSRF 与跨账号劫持
        if (!profile.simulated() && !hasExplicitState) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "真实 OAuth2 回调登录必须携带有效的防 CSRF state 令牌");
        }
        // 纵深防御：无论渠道实现如何，未显式开启 allowSimulation 时绝不允许仿真档案进入公开登录态
        if (profile.simulated() && !properties.isAllowSimulation()) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "生产环境已关闭社交 SSO 离线仿真模式，请配置真实 OAuth2 密钥");
        }

        Long lookupTenant = command.tenantId() != null ? command.tenantId() : TenantContext.getTenantId();
        SocialBindingEntity binding = TenantContext.executeAsTenant(lookupTenant, () ->
                bindingMapper.selectOne(new LambdaQueryWrapper<SocialBindingEntity>()
                        .eq(SocialBindingEntity::getProviderCode, provider.providerCode())
                        .eq(SocialBindingEntity::getOpenId, profile.openId())
                        .eq(SocialBindingEntity::getStatus, "BOUND")
                        .last("LIMIT 1")));

        if (binding == null) {
            String tempBindToken = "bind_" + UUID.randomUUID().toString().replace("-", "");
            PendingBindTicket ticket = new PendingBindTicket(
                    provider.providerCode(),
                    profile.openId(),
                    profile.unionId(),
                    profile.externalNickname(),
                    Instant.now().plusSeconds(TEMP_BIND_TTL_SECONDS)
            );
            storeBindTicket(tempBindToken, ticket);
            return new SocialLoginView(
                    "UNBOUND",
                    "",
                    0L,
                    null,
                    tempBindToken,
                    provider.providerCode(),
                    profile.openId(),
                    profile.externalNickname(),
                    profile.simulated()
            );
        }

        String resolvedDevice = resolveDeviceType(command.deviceType());
        long expectedTenant = lookupTenant == null ? 0L : lookupTenant;
        AuthService authService = authServiceProvider == null ? null : authServiceProvider.getIfAvailable();
        if (authService != null) {
            // 优先委托核心 AuthService 统一校验账号启用态、目标租户一致性、租户生命周期、3 参数 CUSTOM DataScope 与多端审计
            AuthService.SignInResult signIn = authService.issueSessionForUserId(
                    binding.getUserId(), expectedTenant, resolvedDevice, clientIp, userAgent);
            return new SocialLoginView(
                    "AUTHENTICATED",
                    signIn.accessToken(),
                    signIn.expiresInSeconds(),
                    signIn.subject(),
                    "",
                    provider.providerCode(),
                    profile.openId(),
                    profile.externalNickname(),
                    profile.simulated()
            );
        }

        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory == null) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "未检测到 IdentityDirectorySeam 实现，无法完成社交账号会话签发");
        }
        IdentityDirectorySeam.UserCredential credential = directory.findUserById(binding.getUserId())
                .orElseThrow(() -> new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED, "绑定的系统账号不存在"));
        long credTenant = credential.tenantId() == null ? 0L : credential.tenantId();
        if (credTenant != expectedTenant) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "社交绑定记录与目标账号所属租户不一致，已阻断跨租户登录");
        }
        if (!credential.active()) {
            directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                    credential.tenantId(), credential.username(), resolvedDevice,
                    clientIp, userAgent, false, "社交登录失败：绑定账号已停用"));
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "绑定的系统账号已被停用");
        }
        // 即使退化到直签路径，仍强制校验所属租户启用态与到期时间，阻断停用/过期租户绕过登录
        TenantLifecycleSeam tenantLifecycle = tenantLifecycleProvider == null
                ? null : tenantLifecycleProvider.getIfAvailable();
        if (tenantLifecycle != null) {
            try {
                tenantLifecycle.assertTenantActive(credential.tenantId() == null ? 0L : credential.tenantId());
            } catch (BootFatherException ex) {
                directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                        credential.tenantId(), credential.username(), resolvedDevice,
                        clientIp, userAgent, false, "社交登录失败：" + ex.getMessage()));
                throw ex;
            }
        }

        List<String> roles = directory.loadRoleCodes(credential.userId());
        List<String> permissions = directory.loadPermissionCodes(credential.userId());
        DataScopeLevel dataScope = directory.resolveDataScope(credential.userId());
        Set<Long> accessibleDepts = directory.resolveAccessibleDepartmentIds(
                credential.userId(), credential.departmentId(), dataScope);

        AuthSubject subject = new AuthSubject(
                credential.userId(),
                credential.username(),
                credential.displayName(),
                credential.tenantId(),
                credential.departmentId(),
                accessibleDepts,
                roles,
                permissions,
                dataScope,
                resolvedDevice
        );
        IssuedSession session = issueSession(subject, resolvedDevice);
        directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                credential.tenantId(), credential.username(), resolvedDevice, clientIp, userAgent,
                true, "社交 SSO 登录成功 [" + provider.providerCode() + "]"));

        return new SocialLoginView(
                "AUTHENTICATED",
                session.accessToken(),
                session.expiresInSeconds(),
                subject,
                "",
                provider.providerCode(),
                profile.openId(),
                profile.externalNickname(),
                profile.simulated()
        );
    }

    /**
     * 校验临时绑定票据是否存在且未过期（供登录后一键完成社交绑定场景核验）。
     *
     * @param tempBindToken 临时绑定票据
     * @return 有效票据信息，无效或过期返回 {@code null}
     */
    public PendingBindTicket peekBindTicket(String tempBindToken) {
        if (tempBindToken == null || tempBindToken.isBlank()) {
            return null;
        }
        String token = tempBindToken.trim();
        MultiLevelCacheService cache = cacheServiceProvider == null ? null : cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            Optional<PendingBindTicket> cached = cache.get(BIND_TICKET_CACHE_PREFIX + token, PendingBindTicket.class);
            if (cached.isPresent()) {
                PendingBindTicket ticket = cached.get();
                if (ticket.expiresAt() != null && Instant.now().isAfter(ticket.expiresAt())) {
                    cache.evict(BIND_TICKET_CACHE_PREFIX + token);
                    return null;
                }
                return ticket;
            }
        }
        PendingBindTicket ticket = pendingBindTickets.get(token);
        if (ticket == null || (ticket.expiresAt() != null && Instant.now().isAfter(ticket.expiresAt()))) {
            pendingBindTickets.remove(token);
            return null;
        }
        return ticket;
    }

    private void storeBindTicket(String token, PendingBindTicket ticket) {
        MultiLevelCacheService cache = cacheServiceProvider == null ? null : cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            cache.put(BIND_TICKET_CACHE_PREFIX + token, ticket, Duration.ofSeconds(TEMP_BIND_TTL_SECONDS));
            return;
        }
        pruneExpiredBindTickets();
        pendingBindTickets.put(token, ticket);
    }

    private PendingBindTicket consumeBindTicket(String token) {
        MultiLevelCacheService cache = cacheServiceProvider == null ? null : cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            Optional<PendingBindTicket> cached = cache.getAndDelete(
                    BIND_TICKET_CACHE_PREFIX + token, PendingBindTicket.class);
            if (cached.isPresent()) {
                PendingBindTicket ticket = cached.get();
                if (ticket.expiresAt() != null && Instant.now().isAfter(ticket.expiresAt())) {
                    return null;
                }
                return ticket;
            }
        }
        PendingBindTicket ticket = pendingBindTickets.remove(token);
        if (ticket == null || (ticket.expiresAt() != null && Instant.now().isAfter(ticket.expiresAt()))) {
            return null;
        }
        return ticket;
    }

    protected IssuedSession issueSession(AuthSubject subject, String deviceType) {
        StpUtil.login(subject.userId(), deviceType);
        AuthContextHelper.bindSubject(subject);
        return new IssuedSession(StpUtil.getTokenValue(), StpUtil.getTokenTimeout());
    }

    private String resolveDeviceType(String deviceType) {
        return (deviceType == null || deviceType.isBlank()) ? "WEB" : deviceType.trim().toUpperCase(Locale.ROOT);
    }

    private void pruneExpiredBindTickets() {
        if (pendingBindTickets.size() < 256) {
            return;
        }
        Instant now = Instant.now();
        pendingBindTickets.entrySet().removeIf(entry -> now.isAfter(entry.getValue().expiresAt()));
    }

    private void storeOAuthState(String state, String providerCode, String redirectUri) {
        OAuthStateRecord record = new OAuthStateRecord(
                providerCode, redirectUri, Instant.now().plusSeconds(OAUTH_STATE_TTL_SECONDS));
        Instant now = Instant.now();
        MultiLevelCacheService cache = cacheServiceProvider == null ? null : cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            Optional<OAuthStateRecord> existing = cache.get(OAUTH_STATE_CACHE_PREFIX + state, OAuthStateRecord.class);
            if (existing.isPresent()
                    && (existing.get().expiresAt() == null || !now.isAfter(existing.get().expiresAt()))) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "OAuth2 state 已存在，请重新生成防 CSRF 令牌");
            }
            cache.put(OAUTH_STATE_CACHE_PREFIX + state, record, Duration.ofSeconds(OAUTH_STATE_TTL_SECONDS));
            return;
        }
        if (oauthStateStore.size() >= 512) {
            oauthStateStore.entrySet().removeIf(entry -> now.isAfter(entry.getValue().expiresAt()));
        }
        OAuthStateRecord prev = oauthStateStore.putIfAbsent(state, record);
        if (prev != null) {
            if (prev.expiresAt() != null && now.isAfter(prev.expiresAt())) {
                oauthStateStore.put(state, record);
            } else {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "OAuth2 state 已存在，请重新生成防 CSRF 令牌");
            }
        }
    }

    private OAuthStateRecord verifyAndConsumeOAuthState(String state, String expectedProviderCode) {
        OAuthStateRecord record = null;
        MultiLevelCacheService cache = cacheServiceProvider == null ? null : cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            Optional<OAuthStateRecord> cached = cache.getAndDelete(
                    OAUTH_STATE_CACHE_PREFIX + state, OAuthStateRecord.class);
            if (cached.isPresent()) {
                record = cached.get();
            }
        }
        if (record == null) {
            record = oauthStateStore.remove(state);
        }
        if (record == null || (record.expiresAt() != null && Instant.now().isAfter(record.expiresAt()))) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "OAuth2 state 无效或已过期，请重新发起授权登录");
        }
        if (!expectedProviderCode.equalsIgnoreCase(record.providerCode())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "OAuth2 state 与当前登录渠道不匹配，疑似 CSRF 攻击已拦截");
        }
        return record;
    }

    /**
     * 校验 OAuth2 {@code redirectUri} 防止 Open Redirect 开放重定向攻击。
     */
    private void validateRedirectUri(String rawRedirectUri) {
        if (rawRedirectUri == null || rawRedirectUri.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "OAuth2 redirectUri 不能为空");
        }
        final URI uri;
        try {
            uri = URI.create(rawRedirectUri.trim());
        } catch (IllegalArgumentException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "OAuth2 redirectUri 格式非法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "OAuth2 redirectUri 仅允许 http/https 协议");
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "OAuth2 redirectUri 禁止内嵌认证凭据");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "OAuth2 redirectUri 缺少合法主机名");
        }
        if (isAllowedRedirectTarget(scheme, host, uri.getPort())) {
            return;
        }
        throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                "OAuth2 redirectUri 不在允许的回调域名白名单内: " + rawRedirectUri);
    }

    private boolean isAllowedRedirectTarget(String scheme, String host, int port) {
        if ("localhost".equals(host) || "127.0.0.1".equals(host)) {
            return true;
        }
        if ("https".equals(scheme) && ("bootfather.com".equals(host) || host.endsWith(".bootfather.com"))) {
            return true;
        }
        if (properties != null && matchesConfiguredOrigin(properties.getDefaultRedirectUri(), scheme, host, port)) {
            return true;
        }
        if (properties != null && properties.getAllowedRedirectOrigins() != null) {
            for (String allowed : properties.getAllowedRedirectOrigins()) {
                if (matchesConfiguredOrigin(allowed, scheme, host, port)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchesConfiguredOrigin(String candidateUrl, String scheme, String host, int port) {
        if (candidateUrl == null || candidateUrl.isBlank()) {
            return false;
        }
        try {
            URI configured = URI.create(candidateUrl.trim());
            String cfgScheme = configured.getScheme() == null ? "" : configured.getScheme().toLowerCase(Locale.ROOT);
            String cfgHost = configured.getHost() == null ? "" : configured.getHost().toLowerCase(Locale.ROOT);
            return !cfgHost.isBlank()
                    && cfgScheme.equals(scheme)
                    && cfgHost.equals(host)
                    && effectivePort(cfgScheme, configured.getPort()) == effectivePort(scheme, port);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private int effectivePort(String scheme, int port) {
        if (port > 0) {
            return port;
        }
        return "https".equals(scheme) ? 443 : 80;
    }

    private SocialAuthProvider requireProvider(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "providerCode 渠道编码不能为空");
        }
        String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
        if ("WECHAT".equals(normalized)) {
            normalized = "WECHAT_MP";
        }
        SocialAuthProvider provider = providerRegistry.get(normalized);
        if (provider == null) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的社交 SSO 渠道: " + rawCode + "（仅支持 WECHAT_MP / WECOM / DINGTALK / FEISHU）");
        }
        return provider;
    }

    private SocialBindingView toView(SocialBindingEntity e) {
        return new SocialBindingView(
                e.getId(),
                e.getUserId(),
                e.getProviderCode(),
                e.getOpenId(),
                e.getUnionId(),
                e.getExternalNickname(),
                maskWebhookUrl(e.getBotWebhookUrl()),
                e.getStatus(),
                e.getCreatedAt(),
                e.getUpdatedAt()
        );
    }

    private String maskWebhookUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String trimmed = rawUrl.trim();
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("mock://")) {
            return trimmed;
        }
        int queryIdx = trimmed.indexOf('?');
        if (queryIdx > 0) {
            return trimmed.substring(0, queryIdx) + "?***";
        }
        int lastSlash = trimmed.lastIndexOf('/');
        if (lastSlash > 8 && lastSlash < trimmed.length() - 1) {
            return trimmed.substring(0, lastSlash + 1) + "****";
        }
        return "****";
    }

    public record SocialProviderView(
            String providerCode,
            String displayName,
            boolean enabled,
            boolean botNotificationSupported
    ) {
    }

    public record AuthorizeUrlCommand(
            String providerCode,
            String state,
            String redirectUri
    ) {
    }

    public record AuthorizeUrlView(
            String providerCode,
            String displayName,
            String state,
            String redirectUri,
            String authorizeUrl
    ) {
    }

    public record CallbackSimulateCommand(
            String providerCode,
            String authCode,
            String externalNickname,
            Long userId,
            String botWebhookUrl,
            String redirectUri
    ) {
        public CallbackSimulateCommand(String providerCode,
                                       String authCode,
                                       String externalNickname,
                                       Long userId,
                                       String botWebhookUrl) {
            this(providerCode, authCode, externalNickname, userId, botWebhookUrl, null);
        }
    }

    public record BotNotifyCommand(
            String channelCode,
            String webhookUrl,
            Long bindingId,
            String title,
            String markdownContent
    ) {
    }

    public record SocialBindingView(
            Long id,
            Long userId,
            String providerCode,
            String openId,
            String unionId,
            String externalNickname,
            String botWebhookUrl,
            String status,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record PublicSocialLoginCommand(
            String providerCode,
            String authCode,
            String deviceType,
            Long tenantId,
            String externalNickname,
            String redirectUri,
            String state
    ) {
        public PublicSocialLoginCommand(String providerCode,
                                        String authCode,
                                        String deviceType,
                                        Long tenantId,
                                        String externalNickname) {
            this(providerCode, authCode, deviceType, tenantId, externalNickname, null, null);
        }

        public PublicSocialLoginCommand(String providerCode,
                                        String authCode,
                                        String deviceType,
                                        Long tenantId,
                                        String externalNickname,
                                        String redirectUri) {
            this(providerCode, authCode, deviceType, tenantId, externalNickname, redirectUri, null);
        }
    }

    public record OAuthStateRecord(
            String providerCode,
            String redirectUri,
            Instant expiresAt
    ) {
    }

    public record SocialLoginView(
            String status,
            String accessToken,
            long expiresInSeconds,
            AuthSubject subject,
            String tempBindToken,
            String providerCode,
            String openId,
            String externalNickname,
            boolean simulated
    ) {
    }

    public record PendingBindTicket(
            String providerCode,
            String openId,
            String unionId,
            String externalNickname,
            Instant expiresAt
    ) {
    }

    public record IssuedSession(String accessToken, long expiresInSeconds) {
    }
}
