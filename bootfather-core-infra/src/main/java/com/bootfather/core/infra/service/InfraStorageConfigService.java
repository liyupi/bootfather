package com.bootfather.core.infra.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.context.OperatorContextProvider;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.infra.config.ObjectStorageProperties;
import com.bootfather.core.infra.domain.InfraFileRecordEntity;
import com.bootfather.core.infra.domain.InfraStorageConfigEntity;
import com.bootfather.core.infra.mapper.InfraFileRecordMapper;
import com.bootfather.core.infra.mapper.InfraStorageConfigMapper;
import com.bootfather.core.infra.storage.LocalDiskStorageProvider;
import com.bootfather.core.infra.storage.ObjectStorageProvider;
import com.bootfather.core.infra.storage.S3CompatibleStorageProvider;
import com.bootfather.core.tenant.context.TenantContext;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 数据库驱动的动态对象存储配置管理服务（支持控制台免重启切换 Local / MinIO / 阿里云 OSS / 腾讯云 COS）。
 *
 * <p>核心工程保障：
 * ① SecretKey 统一经国密 SM4-CBC 加密落库，对外接口绝不回传明文私钥；
 * ② 文件元数据记录精确存储路由标识 {@code cfg:<configCode>}，历史文件按上传时的配置编码精确回源读取/删除，
 * 切换默认存储后绝不引发历史文件 404 数据丢失；
 * ③ 配置变更通过 Redisson {@code RTopic("bf:cluster:storage:evict")} 向全集群广播缓存失效，无 Redis 时安全退化单机模式。</p>
 */
@Service
public class InfraStorageConfigService {

    /** 数据库动态存储配置在 {@code bf_infra_file_record.storage_provider} 中的标识前缀。 */
    public static final String CONFIG_PROVIDER_PREFIX = "cfg:";

    /** 集群多节点对象存储提供者缓存失效广播主题。 */
    public static final String CLUSTER_STORAGE_EVICT_TOPIC = "bf:cluster:storage:evict";

    private static final Logger log = LoggerFactory.getLogger(InfraStorageConfigService.class);
    private static final Set<String> ALLOWED_PROVIDERS = Set.of(
            "LOCAL", "S3", "MINIO", "ALIYUN_OSS", "TENCENT_COS");
    private static final String DEFAULT_LOCAL_BASE_PATH = "./data/uploads";

    private final InfraStorageConfigMapper configMapper;
    private final SecurityBaselineProperties securityProperties;
    private final OperatorContextProvider operatorContextProvider;
    private final RedissonClient redissonClient;
    private final ObjectStorageProvider defaultStorageProvider;
    private final ObjectStorageProperties storageProperties;
    private final OutboundUrlGuard outboundUrlGuard;
    private final InfraFileRecordMapper fileRecordMapper;
    private final String nodeInstanceId = UUID.randomUUID().toString();
    private volatile Integer topicListenerId;

    private final Map<Long, Optional<ResolvedStorage>> activeStorageCache = new ConcurrentHashMap<>();
    private final Map<String, Optional<ResolvedStorage>> storageByCodeCache = new ConcurrentHashMap<>();
    private final Map<String, Optional<String>> publicDomainByProviderCache = new ConcurrentHashMap<>();
    private final Map<String, Optional<ObjectStorageProvider>> legacyProviderCache = new ConcurrentHashMap<>();
    /**
     * 虚拟线程友好的分段加载锁（替代在 ConcurrentHashMap.computeIfAbsent 中执行 DB 查询，
     * 杜绝 JDK 21 载体线程钉扎死锁；锁序严格为 activeLoadLocks -> codeLoadLocks 单向无环）。
     */
    private final ConcurrentHashMap<Long, ReentrantLock> activeLoadLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> codeLoadLocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> publicDomainLoadLocks = new ConcurrentHashMap<>();
    private final AtomicLong cacheEpoch = new AtomicLong(0L);

    /**
     * 单元测试便捷构造器（无 Redis 广播与默认静态提供者注入）。
     *
     * @param configMapper               存储配置 Mapper
     * @param securityPropertiesProvider 安全属性提供器
     * @param operatorProvider           操作人上下文提供器
     */
    public InfraStorageConfigService(
            InfraStorageConfigMapper configMapper,
            ObjectProvider<SecurityBaselineProperties> securityPropertiesProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider) {
        this(configMapper, securityPropertiesProvider, operatorProvider, null, null, null, null);
    }

    /**
     * 向后兼容的 6 参数构造器（默认启用严格 SSRF 守卫）。
     */
    public InfraStorageConfigService(
            InfraStorageConfigMapper configMapper,
            ObjectProvider<SecurityBaselineProperties> securityPropertiesProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider,
            ObjectProvider<RedissonClient> redissonClientProvider,
            ObjectProvider<ObjectStorageProvider> defaultStorageProvider,
            ObjectProvider<ObjectStorageProperties> storagePropertiesProvider) {
        this(configMapper, securityPropertiesProvider, operatorProvider, redissonClientProvider,
                defaultStorageProvider, storagePropertiesProvider, null);
    }

    /**
     * Spring 自动装配全量构造器（接入集群 Redisson 缓存广播、静态存储 Bean 兼容回退与统一出站 SSRF 守卫）。
     *
     * @param configMapper               存储配置 Mapper
     * @param securityPropertiesProvider 安全属性提供器
     * @param operatorProvider           操作人上下文提供器
     * @param redissonClientProvider     可选 Redisson 客户端提供器
     * @param defaultStorageProvider     可选默认静态对象存储 Bean
     * @param storagePropertiesProvider  可选静态存储属性配置
     * @param outboundUrlGuardProvider   可选出站 URL 防 SSRF 守卫提供器
     */
    public InfraStorageConfigService(
            InfraStorageConfigMapper configMapper,
            ObjectProvider<SecurityBaselineProperties> securityPropertiesProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider,
            ObjectProvider<RedissonClient> redissonClientProvider,
            ObjectProvider<ObjectStorageProvider> defaultStorageProvider,
            ObjectProvider<ObjectStorageProperties> storagePropertiesProvider,
            ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider) {
        this(configMapper, securityPropertiesProvider, operatorProvider, redissonClientProvider,
                defaultStorageProvider, storagePropertiesProvider, outboundUrlGuardProvider, null);
    }

    @Autowired
    public InfraStorageConfigService(
            InfraStorageConfigMapper configMapper,
            ObjectProvider<SecurityBaselineProperties> securityPropertiesProvider,
            ObjectProvider<OperatorContextProvider> operatorProvider,
            ObjectProvider<RedissonClient> redissonClientProvider,
            ObjectProvider<ObjectStorageProvider> defaultStorageProvider,
            ObjectProvider<ObjectStorageProperties> storagePropertiesProvider,
            ObjectProvider<OutboundUrlGuard> outboundUrlGuardProvider,
            ObjectProvider<InfraFileRecordMapper> fileRecordMapperProvider) {
        this.configMapper = configMapper;
        SecurityBaselineProperties resolvedSecurity = securityPropertiesProvider != null
                ? securityPropertiesProvider.getIfAvailable() : null;
        this.securityProperties = resolvedSecurity != null ? resolvedSecurity : new SecurityBaselineProperties();
        this.operatorContextProvider = operatorProvider != null ? operatorProvider.getIfAvailable() : null;
        this.redissonClient = redissonClientProvider != null ? redissonClientProvider.getIfAvailable() : null;
        this.defaultStorageProvider = defaultStorageProvider != null ? defaultStorageProvider.getIfAvailable() : null;
        ObjectStorageProperties resolvedStorage = storagePropertiesProvider != null
                ? storagePropertiesProvider.getIfAvailable() : null;
        this.storageProperties = resolvedStorage != null ? resolvedStorage : new ObjectStorageProperties();
        OutboundUrlGuard resolvedGuard = outboundUrlGuardProvider != null
                ? outboundUrlGuardProvider.getIfAvailable() : null;
        this.outboundUrlGuard = resolvedGuard != null ? resolvedGuard : OutboundUrlGuard.strictDefault();
        this.fileRecordMapper = fileRecordMapperProvider != null ? fileRecordMapperProvider.getIfAvailable() : null;
        subscribeClusterEvictTopic();
    }

    /**
     * 查询当前租户的全部对象存储配置（默认激活项置顶，SecretKey 严格脱敏）。
     *
     * @return 存储配置摘要列表
     */
    public List<StorageConfigSummary> listConfigs() {
        return configMapper.selectList(new LambdaQueryWrapper<InfraStorageConfigEntity>()
                        .orderByDesc(InfraStorageConfigEntity::getIsDefault)
                        .orderByAsc(InfraStorageConfigEntity::getId))
                .stream()
                .map(this::toSummary)
                .toList();
    }

    /**
     * 新增一条动态对象存储配置。
     *
     * @param command 保存命令
     * @return 新建配置摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public StorageConfigSummary createConfig(SaveStorageConfigCommand command) {
        String code = command.configCode().trim();
        if (code.length() > 64) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "存储配置编码长度不能超过 64 个字符");
        }
        Long dup = configMapper.selectCount(new LambdaQueryWrapper<InfraStorageConfigEntity>()
                .eq(InfraStorageConfigEntity::getConfigCode, code));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "存储配置编码已存在: " + code);
        }
        String providerType = normalizeProviderType(command.providerType());
        validateProviderFields(providerType, command.endpoint(), command.bucketName(), command.basePath());
        String sanitizedPublicDomain = sanitizePublicDomain(command.publicDomain());
        String normalizedStatus = normalizeStatus(command.status());

        boolean makeDefault = Boolean.TRUE.equals(command.isDefault());
        if (makeDefault && !"ACTIVE".equals(normalizedStatus)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "仅启用状态（ACTIVE）的存储配置允许设为默认");
        }
        if (makeDefault) {
            clearDefaultFlag();
        }

        InfraStorageConfigEntity entity = new InfraStorageConfigEntity();
        entity.setConfigCode(code);
        entity.setConfigName(command.configName().trim());
        entity.setProviderType(providerType);
        entity.setEndpoint(defaultEmpty(command.endpoint()));
        entity.setRegion(defaultEmpty(command.region()));
        entity.setBucketName(defaultEmpty(command.bucketName()));
        entity.setAccessKey(defaultEmpty(command.accessKey()));
        entity.setSecretKeyEnc(encryptSecret(command.secretKey()));
        entity.setBasePath("LOCAL".equals(providerType)
                ? sanitizePersistedLocalBasePath(command.basePath())
                : defaultEmpty(command.basePath()));
        entity.setPublicDomain(sanitizedPublicDomain);
        entity.setIsDefault(makeDefault ? 1 : 0);
        entity.setStatus(normalizedStatus);
        entity.setRemark(defaultEmpty(command.remark()));
        configMapper.insert(entity);
        evictRuntimeCache();
        return toSummary(entity);
    }

    /**
     * 更新指定存储配置（未传入新 SecretKey 时保留原有加密私钥）。
     *
     * @param id      配置主键
     * @param command 更新命令
     * @return 更新后配置摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public StorageConfigSummary updateConfig(Long id, SaveStorageConfigCommand command) {
        InfraStorageConfigEntity entity = configMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "存储配置不存在: " + id);
        }
        String providerType = (command.providerType() == null || command.providerType().isBlank())
                ? entity.getProviderType()
                : normalizeProviderType(command.providerType());
        String endpoint = command.endpoint() != null ? command.endpoint().trim() : entity.getEndpoint();
        String bucket = command.bucketName() != null ? command.bucketName().trim() : entity.getBucketName();
        String effectiveBasePath = (command.basePath() != null && !command.basePath().isBlank())
                ? command.basePath().trim() : entity.getBasePath();
        validateProviderFields(providerType, endpoint, bucket, effectiveBasePath);

        entity.setConfigName(command.configName().trim());
        entity.setProviderType(providerType);
        entity.setEndpoint(defaultEmpty(endpoint));
        if (command.region() != null) {
            entity.setRegion(command.region().trim());
        }
        entity.setBucketName(defaultEmpty(bucket));
        if (command.accessKey() != null && !command.accessKey().isBlank() && !command.accessKey().contains("*")) {
            entity.setAccessKey(command.accessKey().trim());
        }
        // secretKey 从不向前端回传脱敏星号串（前端仅置空或传全新密钥），因此不能拒收包含 '*' 的合法密钥
        if (command.secretKey() != null && !command.secretKey().isBlank()) {
            entity.setSecretKeyEnc(encryptSecret(command.secretKey()));
        }
        if (command.basePath() != null && !command.basePath().isBlank()) {
            entity.setBasePath("LOCAL".equals(providerType)
                    ? sanitizePersistedLocalBasePath(command.basePath())
                    : command.basePath().trim());
        }
        if (command.publicDomain() != null) {
            entity.setPublicDomain(sanitizePublicDomain(command.publicDomain()));
        }
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status()));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        if (Boolean.TRUE.equals(command.isDefault())) {
            if (!"ACTIVE".equalsIgnoreCase(entity.getStatus())) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "请先启用该存储配置后再设为默认");
            }
            clearDefaultFlag();
            entity.setIsDefault(1);
        } else if (Boolean.FALSE.equals(command.isDefault())) {
            entity.setIsDefault(0);
        } else if (Integer.valueOf(1).equals(entity.getIsDefault())
                && !"ACTIVE".equalsIgnoreCase(entity.getStatus())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "禁止停用当前默认激活的存储配置，请先切换其他默认配置");
        }

        configMapper.updateById(entity);
        evictRuntimeCache();
        return toSummary(entity);
    }

    /**
     * 将指定存储配置切换为当前租户的默认激活存储并立即全集群刷新运行时提供者缓存。
     *
     * @param id 配置主键
     * @return 激活后的配置摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public StorageConfigSummary activateDefault(Long id) {
        InfraStorageConfigEntity entity = configMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "存储配置不存在: " + id);
        }
        if (!"ACTIVE".equalsIgnoreCase(entity.getStatus())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "请先启用该存储配置后再设为默认");
        }
        clearDefaultFlag();
        entity.setIsDefault(1);
        configMapper.updateById(entity);
        evictRuntimeCache();
        return toSummary(entity);
    }

    /**
     * 逻辑删除非默认存储配置。
     *
     * @param id 配置主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteConfig(Long id) {
        InfraStorageConfigEntity entity = configMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "存储配置不存在: " + id);
        }
        if (Integer.valueOf(1).equals(entity.getIsDefault())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "禁止删除当前默认激活的存储配置，请先切换其他配置为默认");
        }
        if (fileRecordMapper != null) {
            Long referenced = fileRecordMapper.selectCount(new LambdaQueryWrapper<InfraFileRecordEntity>()
                    .eq(InfraFileRecordEntity::getStorageProvider, CONFIG_PROVIDER_PREFIX + entity.getConfigCode()));
            if (referenced != null && referenced > 0L) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "仍有 " + referenced + " 条文件记录归属该存储配置，请先迁移或清理关联文件后再删除");
            }
        }
        configMapper.deleteById(id);
        evictRuntimeCache();
    }

    /**
     * 对指定对象存储配置执行真实轻量级连通性探测（本地目录读写检查 / S3 存储桶 HeadBucket 检查）。
     *
     * @param id 配置主键
     * @return 连通性探测结果
     */
    public StorageConnectivityResult testConnectivity(Long id) {
        InfraStorageConfigEntity entity = configMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "存储配置不存在: " + id);
        }
        String providerType = normalizeProviderType(entity.getProviderType());
        long startNanos = System.nanoTime();
        if ("LOCAL".equals(providerType)) {
            return testLocalDirectoryConnectivity(entity, startNanos);
        }
        ObjectStorageProperties props = buildS3Properties(entity);
        S3CompatibleStorageProvider.BucketProbeOutcome outcome =
                S3CompatibleStorageProvider.probeBucketConnectivity(props, outboundUrlGuard);
        long latencyMs = elapsedMs(startNanos);
        return new StorageConnectivityResult(outcome.reachable(), providerType, latencyMs, outcome.message());
    }

    /**
     * 解析当前租户的数据库默认动态存储（含 {@code cfg:<configCode>} 存储路由标识与可选 CDN 公网域名）。
     * 若命中开箱默认本地种子（{@code basePath="./data/uploads"}）或无激活自定义配置，则返回空以交由静态 Bean 兜底。
     *
     * @return 可选已解析的动态存储描述符
     */
    public Optional<ResolvedStorage> resolveActiveStorage() {
        long tenantId = resolveTenantId();
        Optional<ResolvedStorage> cached = activeStorageCache.get(tenantId);
        if (cached != null) {
            return cached;
        }
        ReentrantLock lock = activeLoadLocks.computeIfAbsent(tenantId, k -> new ReentrantLock());
        lock.lock();
        try {
            cached = activeStorageCache.get(tenantId);
            if (cached != null) {
                return cached;
            }
            long epochBefore = cacheEpoch.get();
            Optional<ResolvedStorage> loaded = loadActiveCustomStorage();
            if (cacheEpoch.get() == epochBefore) {
                activeStorageCache.put(tenantId, loaded);
            }
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 解析当前租户的数据库动态存储提供者（向后兼容旧调用方）。
     *
     * @return 可选动态对象存储提供者
     */
    public Optional<ObjectStorageProvider> resolveActiveCustomProvider() {
        return resolveActiveStorage().map(ResolvedStorage::provider);
    }

    /**
     * 按文件记录持久化的 {@code storage_provider} 标识精确解析对应的对象存储提供者。
     *
     * <p>为何不能走当前激活存储：运维切换默认存储（如 Local → 阿里云 OSS → 腾讯云 COS）后，
     * 历史文件物理字节仍停留在原存储桶/目录中，必须按文件自身记录的 {@code cfg:<configCode>}、
     * {@code local} 或 {@code s3} 精确回源读取与删除。</p>
     *
     * @param storageProvider 文件记录中的 {@code storage_provider} 值
     * @return 匹配的对象存储提供者
     */
    public Optional<ObjectStorageProvider> resolveStorageProviderByCode(String storageProvider) {
        if (storageProvider == null || storageProvider.isBlank()) {
            return Optional.ofNullable(defaultStorageProvider);
        }
        String trimmed = storageProvider.trim();
        if (trimmed.startsWith(CONFIG_PROVIDER_PREFIX)) {
            String configCode = trimmed.substring(CONFIG_PROVIDER_PREFIX.length()).trim();
            if (configCode.isEmpty()) {
                return Optional.empty();
            }
            return resolveStorageByConfigCode(configCode).map(ResolvedStorage::provider);
        }
        if ("local".equalsIgnoreCase(trimmed)) {
            return resolveLegacyLocalProvider();
        }
        if ("s3".equalsIgnoreCase(trimmed)) {
            return resolveLegacyS3Provider();
        }
        if (defaultStorageProvider != null && trimmed.equalsIgnoreCase(defaultStorageProvider.providerCode())) {
            return Optional.of(defaultStorageProvider);
        }
        return Optional.empty();
    }

    /**
     * 按文件记录的 {@code storage_provider} 标识解析对应配置的外网/CDN 访问域名（带缓存，避免列表 N+1 查询）。
     *
     * @param storageProvider 文件记录中的 {@code storage_provider} 值
     * @return 非空公网域名（未配置返回空）
     */
    public Optional<String> resolvePublicDomainByCode(String storageProvider) {
        if (storageProvider == null || storageProvider.isBlank()) {
            return Optional.empty();
        }
        String trimmed = storageProvider.trim();
        if (trimmed.startsWith(CONFIG_PROVIDER_PREFIX)) {
            String configCode = trimmed.substring(CONFIG_PROVIDER_PREFIX.length()).trim();
            if (configCode.isEmpty()) {
                return Optional.empty();
            }
            return resolveStorageByConfigCode(configCode)
                    .map(ResolvedStorage::publicDomain)
                    .filter(d -> d != null && !d.isBlank());
        }
        long tenantId = resolveTenantId();
        String cacheKey = tenantId + ":" + trimmed.toLowerCase(Locale.ROOT);
        Optional<String> cached = publicDomainByProviderCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        ReentrantLock lock = publicDomainLoadLocks.computeIfAbsent(cacheKey, k -> new ReentrantLock());
        lock.lock();
        try {
            cached = publicDomainByProviderCache.get(cacheKey);
            if (cached != null) {
                return cached;
            }
            long epochBefore = cacheEpoch.get();
            Optional<String> loaded = loadLegacyPublicDomain(trimmed);
            if (cacheEpoch.get() == epochBefore) {
                publicDomainByProviderCache.put(cacheKey, loaded);
            }
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    /**
     * 应用关闭时注销 Redisson 集群存储失效监听，防止资源泄漏。
     */
    @PreDestroy
    public void shutdownListener() {
        Integer id = this.topicListenerId;
        if (redissonClient != null && id != null) {
            try {
                redissonClient.getTopic(CLUSTER_STORAGE_EVICT_TOPIC, StringCodec.INSTANCE).removeListener(id);
            } catch (Exception ex) {
                log.debug("Failed to detach cluster storage evict listener: {}", ex.getMessage());
            } finally {
                this.topicListenerId = null;
            }
        }
        closeAllCachedProviders();
    }

    /**
     * 清除指定租户在当前节点上的全部存储提供者缓存并释放已淘汰 S3 客户端线程池。
     *
     * @param tenantId 租户主键
     */
    public void evictLocalCache(long tenantId) {
        cacheEpoch.incrementAndGet();
        String prefix = tenantId + ":";
        java.util.Set<ObjectStorageProvider> toClose = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        Optional<ResolvedStorage> removedActive = activeStorageCache.remove(tenantId);
        if (removedActive != null && removedActive.isPresent()) {
            toClose.add(removedActive.get().provider());
        }
        for (String key : List.copyOf(storageByCodeCache.keySet())) {
            if (key.startsWith(prefix)) {
                Optional<ResolvedStorage> removed = storageByCodeCache.remove(key);
                if (removed != null && removed.isPresent()) {
                    toClose.add(removed.get().provider());
                }
            }
        }
        publicDomainByProviderCache.keySet().removeIf(key -> key.startsWith(prefix));
        for (ObjectStorageProvider provider : toClose) {
            closeProviderSafely(provider);
        }
    }

    private Optional<ResolvedStorage> loadActiveCustomStorage() {
        InfraStorageConfigEntity active = configMapper.selectOne(new LambdaQueryWrapper<InfraStorageConfigEntity>()
                .eq(InfraStorageConfigEntity::getIsDefault, 1)
                .eq(InfraStorageConfigEntity::getStatus, "ACTIVE")
                .last("LIMIT 1"));
        if (active == null) {
            return Optional.empty();
        }
        if (isPlatformDefaultLocalSeed(active)
                && defaultStorageProvider != null
                && "local".equalsIgnoreCase(defaultStorageProvider.providerCode())) {
            // 仅在平台租户 0 且静态默认存储同为 local 时直通默认 Bean，保持与 bootfather.storage.local-dir 属性兼容；
            // 静态为 s3 或子租户配置时走动态解析，避免切换 LOCAL 无效或子租户绕过 tenant-{id} 沙箱
            return Optional.empty();
        }
        return resolveStorageByConfigCode(active.getConfigCode());
    }

    private Optional<ResolvedStorage> resolveStorageByConfigCode(String configCode) {
        long tenantId = resolveTenantId();
        String cacheKey = tenantId + ":" + configCode;
        Optional<ResolvedStorage> cached = storageByCodeCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        ReentrantLock lock = codeLoadLocks.computeIfAbsent(cacheKey, k -> new ReentrantLock());
        lock.lock();
        try {
            cached = storageByCodeCache.get(cacheKey);
            if (cached != null) {
                return cached;
            }
            long epochBefore = cacheEpoch.get();
            // 历史文件下载/删除不限定 is_default=1 或 ACTIVE，确保切换/停用配置后存量文件依旧可读可删
            InfraStorageConfigEntity entity = configMapper.selectOne(new LambdaQueryWrapper<InfraStorageConfigEntity>()
                    .eq(InfraStorageConfigEntity::getConfigCode, configCode)
                    .last("LIMIT 1"));
            Optional<ResolvedStorage> loaded;
            if (entity == null) {
                loaded = Optional.empty();
            } else {
                ObjectStorageProvider provider = isPlatformDefaultLocalSeed(entity)
                        ? resolveLegacyLocalProvider().orElseGet(() -> buildProviderFromEntity(entity))
                        : buildProviderFromEntity(entity);
                loaded = Optional.of(new ResolvedStorage(
                        CONFIG_PROVIDER_PREFIX + entity.getConfigCode(),
                        provider,
                        defaultEmpty(entity.getPublicDomain())));
            }
            if (cacheEpoch.get() == epochBefore) {
                storageByCodeCache.put(cacheKey, loaded);
            }
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    private Optional<String> loadLegacyPublicDomain(String legacyCode) {
        if ("local".equalsIgnoreCase(legacyCode)) {
            InfraStorageConfigEntity entity = configMapper.selectOne(new LambdaQueryWrapper<InfraStorageConfigEntity>()
                    .eq(InfraStorageConfigEntity::getProviderType, "LOCAL")
                    .orderByDesc(InfraStorageConfigEntity::getIsDefault)
                    .orderByAsc(InfraStorageConfigEntity::getId)
                    .last("LIMIT 1"));
            if (entity != null && entity.getPublicDomain() != null && !entity.getPublicDomain().isBlank()) {
                return Optional.of(entity.getPublicDomain().trim());
            }
        }
        return Optional.empty();
    }

    private Optional<ObjectStorageProvider> resolveLegacyLocalProvider() {
        if (defaultStorageProvider != null && "local".equalsIgnoreCase(defaultStorageProvider.providerCode())) {
            return Optional.of(defaultStorageProvider);
        }
        return legacyProviderCache.computeIfAbsent("local", k -> {
            ObjectStorageProperties props = new ObjectStorageProperties();
            props.setProvider("local");
            String localDir = (storageProperties != null && storageProperties.getLocalDir() != null
                    && !storageProperties.getLocalDir().isBlank())
                    ? storageProperties.getLocalDir() : DEFAULT_LOCAL_BASE_PATH;
            props.setLocalDir(localDir);
            return Optional.of(new LocalDiskStorageProvider(props));
        });
    }

    private Optional<ObjectStorageProvider> resolveLegacyS3Provider() {
        if (defaultStorageProvider != null && "s3".equalsIgnoreCase(defaultStorageProvider.providerCode())) {
            return Optional.of(defaultStorageProvider);
        }
        return legacyProviderCache.computeIfAbsent("s3", k -> {
            if (storageProperties != null && storageProperties.getS3Endpoint() != null
                    && !storageProperties.getS3Endpoint().isBlank()) {
                return Optional.of(new S3CompatibleStorageProvider(storageProperties, outboundUrlGuard));
            }
            return Optional.empty();
        });
    }

    private boolean isPlatformDefaultLocalSeed(InfraStorageConfigEntity entity) {
        if (!"LOCAL".equalsIgnoreCase(entity.getProviderType())) {
            return false;
        }
        long tenantId = entity.getTenantId() != null ? entity.getTenantId() : resolveTenantId();
        if (tenantId != 0L) {
            return false;
        }
        String basePath = entity.getBasePath();
        return basePath == null || basePath.isBlank() || DEFAULT_LOCAL_BASE_PATH.equals(basePath.trim());
    }

    private ObjectStorageProvider buildProviderFromEntity(InfraStorageConfigEntity entity) {
        if ("LOCAL".equalsIgnoreCase(entity.getProviderType())) {
            ObjectStorageProperties props = new ObjectStorageProperties();
            props.setProvider("local");
            long tenantId = entity.getTenantId() != null ? entity.getTenantId() : resolveTenantId();
            Path sandboxedDir = resolveSandboxedLocalPath(entity.getBasePath(), tenantId);
            props.setLocalDir(sandboxedDir.toString());
            return new LocalDiskStorageProvider(props);
        }
        return new S3CompatibleStorageProvider(buildS3Properties(entity), outboundUrlGuard);
    }

    private ObjectStorageProperties buildS3Properties(InfraStorageConfigEntity entity) {
        ObjectStorageProperties props = new ObjectStorageProperties();
        props.setProvider("s3");
        props.setS3Endpoint(entity.getEndpoint());
        props.setS3Region(entity.getRegion());
        props.setS3Bucket(entity.getBucketName());
        props.setS3AccessKey(entity.getAccessKey());
        props.setS3SecretKey(decryptSecret(entity.getSecretKeyEnc()));
        return props;
    }

    private StorageConnectivityResult testLocalDirectoryConnectivity(InfraStorageConfigEntity entity, long startNanos) {
        Path targetDir;
        if (isPlatformDefaultLocalSeed(entity)) {
            targetDir = resolveConfiguredLocalRootDir();
        } else {
            long tenantId = entity.getTenantId() != null ? entity.getTenantId() : resolveTenantId();
            targetDir = resolveSandboxedLocalPath(entity.getBasePath(), tenantId);
        }
        Path probeFile = targetDir.resolve(".bf-probe-" + UUID.randomUUID().toString().substring(0, 8));
        try {
            Files.createDirectories(targetDir);
            Files.writeString(probeFile, "ok");
            boolean readable = Files.isReadable(probeFile);
            Files.deleteIfExists(probeFile);
            long latencyMs = elapsedMs(startNanos);
            if (!readable) {
                return new StorageConnectivityResult(false, "LOCAL", latencyMs,
                        "本地存储目录不可读: " + targetDir);
            }
            return new StorageConnectivityResult(true, "LOCAL", latencyMs,
                    "本地存储目录读写连通正常: " + targetDir);
        } catch (IOException | SecurityException ex) {
            try {
                Files.deleteIfExists(probeFile);
            } catch (IOException ignored) {
                // 清理失败不覆盖主异常诊断信息
            }
            return new StorageConnectivityResult(false, "LOCAL", elapsedMs(startNanos),
                    "本地存储目录不可访问: " + ex.getMessage());
        }
    }

    private long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private void clearDefaultFlag() {
        InfraStorageConfigEntity patch = new InfraStorageConfigEntity();
        patch.setIsDefault(0);
        configMapper.update(patch, new LambdaQueryWrapper<InfraStorageConfigEntity>()
                .eq(InfraStorageConfigEntity::getIsDefault, 1));
    }

    private void evictRuntimeCache() {
        long tenantId = resolveTenantId();
        AfterCommitExecutor.runAfterCommit(() -> {
            evictLocalCache(tenantId);
            publishClusterEvict(tenantId);
        });
    }

    private void subscribeClusterEvictTopic() {
        if (redissonClient == null) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_STORAGE_EVICT_TOPIC, StringCodec.INSTANCE);
            this.topicListenerId = topic.addListener(String.class, (channel, msg) -> handleClusterEvictMessage(msg));
        } catch (Exception ex) {
            log.warn("Cluster storage config eviction subscription skipped: {}", ex.getMessage());
        }
    }

    private void publishClusterEvict(long tenantId) {
        if (redissonClient == null) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(CLUSTER_STORAGE_EVICT_TOPIC, StringCodec.INSTANCE);
            topic.publish(nodeInstanceId + "|" + tenantId);
        } catch (Exception ex) {
            log.debug("Cluster storage config evict broadcast skipped: {}", ex.getMessage());
        }
    }

    void handleClusterEvictMessage(String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        int sep = message.indexOf('|');
        if (sep <= 0 || sep >= message.length() - 1) {
            return;
        }
        String senderId = message.substring(0, sep);
        if (nodeInstanceId.equals(senderId)) {
            return;
        }
        String tenantPart = message.substring(sep + 1).trim();
        try {
            long tenantId = Long.parseLong(tenantPart);
            evictLocalCache(tenantId);
        } catch (NumberFormatException ignored) {
            closeAllCachedProviders();
        }
    }

    private void closeAllCachedProviders() {
        java.util.Set<ObjectStorageProvider> toClose = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        activeStorageCache.values().forEach(opt -> opt.ifPresent(r -> toClose.add(r.provider())));
        storageByCodeCache.values().forEach(opt -> opt.ifPresent(r -> toClose.add(r.provider())));
        legacyProviderCache.values().forEach(opt -> opt.ifPresent(toClose::add));
        activeStorageCache.clear();
        storageByCodeCache.clear();
        publicDomainByProviderCache.clear();
        legacyProviderCache.clear();
        for (ObjectStorageProvider provider : toClose) {
            closeProviderSafely(provider);
        }
    }

    private void closeProviderSafely(ObjectStorageProvider provider) {
        if (provider == null || provider == defaultStorageProvider) {
            return;
        }
        if (provider instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ex) {
                log.debug("Failed to close evicted storage provider: {}", ex.getMessage());
            }
        }
    }

    private String sanitizePublicDomain(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "公网访问域名不能包含控制字符");
            }
        }
        final URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "公网访问域名格式非法（仅支持 http/https）");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!"http".equals(scheme) && !"https".equals(scheme))
                || uri.getHost() == null || uri.getHost().isBlank()
                || (uri.getUserInfo() != null && !uri.getUserInfo().isBlank())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "公网访问域名仅支持合法的 http/https 地址且禁止携带认证信息");
        }
        return trimmed;
    }

    private long resolveTenantId() {
        if (operatorContextProvider != null && operatorContextProvider.currentTenantId() != null) {
            return operatorContextProvider.currentTenantId();
        }
        return TenantContext.getTenantId();
    }

    private String normalizeProviderType(String raw) {
        String normalized = (raw == null || raw.isBlank()) ? "LOCAL" : raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_PROVIDERS.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的存储提供方类型: " + raw + "（允许: LOCAL / S3 / MINIO / ALIYUN_OSS / TENCENT_COS）");
        }
        return normalized;
    }

    private void validateProviderFields(String providerType, String endpoint, String bucketName, String basePath) {
        if ("LOCAL".equals(providerType)) {
            resolveSandboxedLocalPath(basePath, resolveTenantId());
            return;
        }
        if (endpoint == null || endpoint.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "云存储/S3 模式必须配置 Endpoint 端点地址");
        }
        if (bucketName == null || bucketName.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "云存储/S3 模式必须配置 Bucket 存储桶名称");
        }
        String normalizedEndpoint = S3CompatibleStorageProvider.normalizeEndpoint(endpoint);
        outboundUrlGuard.validateAndParse(normalizedEndpoint, "对象存储 S3/OSS/COS Endpoint");
    }

    private Path resolveConfiguredLocalRootDir() {
        String configured = (storageProperties != null && storageProperties.getLocalDir() != null
                && !storageProperties.getLocalDir().isBlank())
                ? storageProperties.getLocalDir().trim() : DEFAULT_LOCAL_BASE_PATH;
        return Path.of(configured).toAbsolutePath().normalize();
    }

    /**
     * 将动态配置的 LOCAL 存储路径严格沙箱化至 {@code <bootfather.storage.local-dir>/tenant-<tenantId>} 下，
     * 彻底阻断 {@code ..} 路径穿越以及 {@code /etc}、{@code /tmp} 等宿主机绝对路径越权读写。
     */
    Path resolveSandboxedLocalPath(String rawBasePath, long tenantId) {
        Path rootDir = resolveConfiguredLocalRootDir();
        Path tenantRoot = rootDir.resolve("tenant-" + tenantId).toAbsolutePath().normalize();
        if (rawBasePath == null || rawBasePath.isBlank() || DEFAULT_LOCAL_BASE_PATH.equals(rawBasePath.trim())) {
            return tenantRoot;
        }
        String trimmed = rawBasePath.trim();
        if (trimmed.contains("..") || trimmed.indexOf('\0') >= 0 || trimmed.contains("\\")) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "本地存储目录禁止包含路径穿越或非法字符: " + rawBasePath);
        }
        Path candidate = Path.of(trimmed);
        Path normalized = candidate.isAbsolute()
                ? candidate.toAbsolutePath().normalize()
                : tenantRoot.resolve(candidate).toAbsolutePath().normalize();
        if (!normalized.startsWith(rootDir) || !normalized.startsWith(tenantRoot)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "本地存储目录越界，必须限定在系统授权的租户沙箱目录内: " + rawBasePath);
        }
        return normalized;
    }

    private String sanitizePersistedLocalBasePath(String rawBasePath) {
        if (rawBasePath == null || rawBasePath.isBlank()) {
            return DEFAULT_LOCAL_BASE_PATH;
        }
        return rawBasePath.trim();
    }

    private String encryptSecret(String plainSecret) {
        if (plainSecret == null || plainSecret.isBlank()) {
            return "";
        }
        return SmCryptoToolkit.sm4EncryptCbc(plainSecret.trim(), securityProperties.getFieldSm4Key());
    }

    private String decryptSecret(String encryptedSecret) {
        if (encryptedSecret == null || encryptedSecret.isBlank()) {
            return "";
        }
        return SmCryptoToolkit.sm4DecryptCbc(encryptedSecret, securityProperties.getFieldSm4Key());
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法存储配置状态: " + status + "（仅支持 ACTIVE / DISABLED）");
        }
        return normalized;
    }

    private String defaultEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private StorageConfigSummary toSummary(InfraStorageConfigEntity e) {
        boolean hasSecret = e.getSecretKeyEnc() != null && !e.getSecretKeyEnc().isBlank();
        return new StorageConfigSummary(
                e.getId(),
                e.getConfigCode(),
                e.getConfigName(),
                e.getProviderType(),
                e.getEndpoint(),
                e.getRegion(),
                e.getBucketName(),
                maskAccessKey(e.getAccessKey()),
                hasSecret,
                e.getBasePath(),
                e.getPublicDomain(),
                Integer.valueOf(1).equals(e.getIsDefault()),
                e.getStatus(),
                e.getRemark(),
                e.getUpdatedAt()
        );
    }

    private String maskAccessKey(String accessKey) {
        if (accessKey == null || accessKey.isBlank()) {
            return "";
        }
        if (accessKey.length() <= 6) {
            return "***";
        }
        return accessKey.substring(0, 3) + "****" + accessKey.substring(accessKey.length() - 3);
    }

    /**
     * 已解析的数据库动态存储绑定（包含持久化路由标识 {@code cfg:<configCode>}、底层提供者与可选公网域名）。
     */
    public record ResolvedStorage(
            String storageProviderCode,
            ObjectStorageProvider provider,
            String publicDomain
    ) {
    }

    /**
     * 对象存储连通性探测响应载荷。
     */
    public record StorageConnectivityResult(
            boolean reachable,
            String providerType,
            long latencyMs,
            String message
    ) {
    }

    /**
     * 对象存储配置摘要（SecretKey 仅暴露是否已配置布尔标记，绝不返回明文）。
     */
    public record StorageConfigSummary(
            Long id,
            String configCode,
            String configName,
            String providerType,
            String endpoint,
            String region,
            String bucketName,
            String accessKeyMasked,
            boolean secretKeyConfigured,
            String basePath,
            String publicDomain,
            boolean isDefault,
            String status,
            String remark,
            LocalDateTime updatedAt
    ) {
    }

    /**
     * 新增/编辑对象存储配置命令对象。
     */
    public record SaveStorageConfigCommand(
            String configCode,
            String configName,
            String providerType,
            String endpoint,
            String region,
            String bucketName,
            String accessKey,
            String secretKey,
            String basePath,
            String publicDomain,
            Boolean isDefault,
            String status,
            String remark
    ) {
    }
}
