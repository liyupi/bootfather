package com.bootfather.core.tenant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.DistributedLockService;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.framework.sensitive.Sensitive;
import com.bootfather.core.framework.sensitive.SensitiveStrategy;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.core.tenant.domain.TenantAccountEntity;
import com.bootfather.core.tenant.mapper.TenantAccountMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 租户全生命周期管理服务（提供分页查询、创建自动自举、套餐配额变更、公开目录与停用/删除保护）。
 */
@Service
public class TenantAccountService {

    private static final long PLATFORM_DEFAULT_TENANT_ID = 0L;

    private final TenantAccountMapper tenantAccountMapper;
    private final TenantPackageService tenantPackageService;
    private final ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> bootstrapCallbackProvider;
    private final ObjectProvider<MultiLevelCacheService> cacheServiceProvider;
    private final ObjectProvider<DistributedLockService> lockServiceProvider;
    private final TransactionTemplate transactionTemplate;

    public TenantAccountService(TenantAccountMapper tenantAccountMapper) {
        this(tenantAccountMapper, null, null, null, null, null);
    }

    public TenantAccountService(TenantAccountMapper tenantAccountMapper,
                                TenantPackageService tenantPackageService,
                                ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> bootstrapCallbackProvider) {
        this(tenantAccountMapper, tenantPackageService, bootstrapCallbackProvider, null, null, null);
    }

    public TenantAccountService(TenantAccountMapper tenantAccountMapper,
                                TenantPackageService tenantPackageService,
                                ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> bootstrapCallbackProvider,
                                ObjectProvider<MultiLevelCacheService> cacheServiceProvider) {
        this(tenantAccountMapper, tenantPackageService, bootstrapCallbackProvider, cacheServiceProvider, null, null);
    }

    @Autowired
    public TenantAccountService(TenantAccountMapper tenantAccountMapper,
                                TenantPackageService tenantPackageService,
                                ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> bootstrapCallbackProvider,
                                ObjectProvider<MultiLevelCacheService> cacheServiceProvider,
                                ObjectProvider<DistributedLockService> lockServiceProvider,
                                ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.tenantAccountMapper = tenantAccountMapper;
        this.tenantPackageService = tenantPackageService;
        this.bootstrapCallbackProvider = bootstrapCallbackProvider;
        this.cacheServiceProvider = cacheServiceProvider;
        this.lockServiceProvider = lockServiceProvider;
        PlatformTransactionManager txManager = txManagerProvider != null ? txManagerProvider.getIfAvailable() : null;
        this.transactionTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
    }

    /**
     * 分页检索租户列表。
     *
     * @param query  分页与关键字条件
     * @param status 可选状态筛选
     * @return 租户分页视图
     */
    public PageResult<TenantSummary> pageTenants(PageQuery query, String status) {
        assertPlatformTenant();
        LambdaQueryWrapper<TenantAccountEntity> wrapper = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            wrapper.eq(TenantAccountEntity::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(TenantAccountEntity::getTenantCode, kw)
                    .or().like(TenantAccountEntity::getTenantName, kw)
                    .or().like(TenantAccountEntity::getContactName, kw));
        }
        wrapper.orderByAsc(TenantAccountEntity::getId);
        Page<TenantAccountEntity> page = tenantAccountMapper.selectPage(
                new Page<>(query.getPage(), query.getPageSize()), wrapper);
        return PageResult.from(page, this::toSummary);
    }

    /**
     * 根据主键查询单个租户详情。
     *
     * @param id 租户 ID
     * @return 租户视图
     */
    public TenantSummary getTenant(Long id) {
        assertPlatformTenant();
        TenantAccountEntity entity = tenantAccountMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "租户不存在: " + id);
        }
        return toSummary(entity);
    }

    /**
     * 查询可供登录页选择的有效租户精简清单（仅暴露 ID、编码与名称，零敏感字段）。
     *
     * @return 公开有效租户选项列表
     */
    public List<PublicTenantOption> listPublicTenantOptions() {
        LocalDateTime now = LocalDateTime.now();
        return tenantAccountMapper.selectList(new LambdaQueryWrapper<TenantAccountEntity>()
                        .eq(TenantAccountEntity::getStatus, "ACTIVE")
                        .orderByAsc(TenantAccountEntity::getId))
                .stream()
                .filter(t -> t.getExpireAt() == null || t.getExpireAt().isAfter(now))
                .map(t -> new PublicTenantOption(t.getId(), t.getTenantCode(), t.getTenantName()))
                .toList();
    }

    /**
     * 创建新租户、校验编码唯一性并自动通过 {@link TenantLifecycleSeam.TenantBootstrapCallback}
     * 初始化新租户根部门、{@code TENANT_ADMIN} 角色与初始管理员账号。
     *
     * @param command 创建参数
     * @return 新建租户视图（含自动初始化管理员摘要）
     */
    public TenantSummary createTenant(SaveTenantCommand command) {
        assertPlatformTenant();
        String normalizedCode = command.tenantCode().trim().toUpperCase(Locale.ROOT);
        DistributedLockService lockService = lockServiceProvider != null ? lockServiceProvider.getIfAvailable() : null;
        java.util.function.Supplier<TenantSummary> txAction = () -> transactionTemplate != null
                ? transactionTemplate.execute(status -> doCreateTenant(command, normalizedCode))
                : doCreateTenant(command, normalizedCode);
        if (lockService != null) {
            return lockService.executeWithLock(
                    "tenant:create:" + normalizedCode,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(30),
                    txAction);
        }
        return txAction.get();
    }

    private TenantSummary doCreateTenant(SaveTenantCommand command, String normalizedCode) {
        Long existing = tenantAccountMapper.selectCount(new LambdaQueryWrapper<TenantAccountEntity>()
                .eq(TenantAccountEntity::getTenantCode, normalizedCode));
        if (existing != null && existing > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "租户编码已存在: " + normalizedCode);
        }

        // 保持 null 表示未绑定套餐（不裁剪）；非空列表（含空列表 []）表示严格按套餐权限白名单初始化
        List<Long> packagePermissions = null;
        Integer packageDefaultMaxUsers = null;
        if (command.packageId() != null && tenantPackageService != null) {
            TenantPackageService.TenantPackageSummary pkg = tenantPackageService.getPackage(command.packageId());
            packagePermissions = pkg.permissionIds() == null ? Collections.emptyList() : pkg.permissionIds();
            packageDefaultMaxUsers = pkg.maxUsersDefault();
        }

        TenantAccountEntity entity = new TenantAccountEntity();
        entity.setTenantCode(normalizedCode);
        entity.setTenantName(command.tenantName().trim());
        entity.setContactName(command.contactName() == null ? "" : command.contactName().trim());
        entity.setContactPhone(command.contactPhone() == null ? "" : command.contactPhone().trim());
        entity.setStatus(isBlank(command.status()) ? "ACTIVE" : command.status().trim().toUpperCase(Locale.ROOT));
        entity.setPackageTier(isBlank(command.packageTier())
                ? "STANDARD" : command.packageTier().trim().toUpperCase(Locale.ROOT));
        entity.setPackageId(command.packageId());
        int resolvedMaxUsers = (command.maxUsers() != null && command.maxUsers() > 0)
                ? command.maxUsers()
                : (packageDefaultMaxUsers != null && packageDefaultMaxUsers > 0 ? packageDefaultMaxUsers : 50);
        entity.setMaxUsers(resolvedMaxUsers);
        entity.setExpireAt(command.expireAt());
        tenantAccountMapper.insert(entity);
        evictTenantStateCache(entity.getId());

        TenantLifecycleSeam.BootstrapResult bootstrapResult = null;
        TenantLifecycleSeam.TenantBootstrapCallback callback = bootstrapCallbackProvider != null
                ? bootstrapCallbackProvider.getIfAvailable()
                : null;
        if (callback != null && entity.getId() != null && entity.getId() > 0L) {
            List<Long> permSnapshot = packagePermissions;
            bootstrapResult = TenantContext.executeAsTenant(entity.getId(), () -> callback.provisionTenantAdmin(
                    entity.getId(),
                    entity.getTenantCode(),
                    entity.getTenantName(),
                    command.adminUsername(),
                    command.adminPassword(),
                    permSnapshot));
        }
        return toSummary(entity, bootstrapResult);
    }

    /**
     * 更新租户信息与套餐配额（禁止停用平台默认租户 {@code 0}）。
     *
     * @param id      租户 ID
     * @param command 更新载荷
     * @return 更新后租户视图
     */
    @Transactional(rollbackFor = Exception.class)
    public TenantSummary updateTenant(Long id, SaveTenantCommand command) {
        assertPlatformTenant();
        TenantAccountEntity entity = tenantAccountMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "租户不存在: " + id);
        }
        if (PLATFORM_DEFAULT_TENANT_ID == id
                && !isBlank(command.status())
                && !"ACTIVE".equalsIgnoreCase(command.status().trim())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止停用平台默认租户");
        }
        if (PLATFORM_DEFAULT_TENANT_ID == id && command.expireAt() != null) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止为平台默认租户设置到期时间");
        }
        if (!isBlank(command.tenantName())) {
            entity.setTenantName(command.tenantName().trim());
        }
        if (command.contactName() != null) {
            entity.setContactName(command.contactName().trim());
        }
        if (command.contactPhone() != null && !command.contactPhone().contains("*")) {
            entity.setContactPhone(command.contactPhone().trim());
        }
        if (!isBlank(command.status())) {
            entity.setStatus(command.status().trim().toUpperCase(Locale.ROOT));
        }
        Long previousPackageId = entity.getPackageId();
        if (!isBlank(command.packageTier())) {
            entity.setPackageTier(command.packageTier().trim().toUpperCase(Locale.ROOT));
        }
        if (command.packageId() != null) {
            if (tenantPackageService != null) {
                tenantPackageService.getPackage(command.packageId());
            }
            entity.setPackageId(command.packageId());
        }
        if (command.maxUsers() != null && command.maxUsers() > 0) {
            entity.setMaxUsers(command.maxUsers());
        }
        if (command.expireAt() != null) {
            entity.setExpireAt(command.expireAt());
        }
        if (tenantAccountMapper.updateById(entity) == 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "租户数据已被并发修改，请刷新后重试");
        }
        evictTenantStateCache(entity.getId());

        if (command.packageId() != null
                && !Objects.equals(previousPackageId, command.packageId())
                && id > PLATFORM_DEFAULT_TENANT_ID
                && tenantPackageService != null
                && bootstrapCallbackProvider != null) {
            TenantLifecycleSeam.TenantBootstrapCallback callback = bootstrapCallbackProvider.getIfAvailable();
            if (callback != null) {
                List<Long> allowedPerms = tenantPackageService.findPermissionIdsByPackageId(command.packageId())
                        .orElse(Collections.emptyList());
                TenantContext.runAsTenant(id, () -> callback.syncTenantPackagePermissions(id, allowedPerms));
            }
        }
        return toSummary(entity);
    }

    /**
     * 逻辑删除租户（平台默认租户 {@code 0} 受永久保护禁止删除）。
     *
     * @param id 租户 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteTenant(Long id) {
        assertPlatformTenant();
        if (Long.valueOf(PLATFORM_DEFAULT_TENANT_ID).equals(id)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止删除平台默认租户");
        }
        TenantAccountEntity entity = tenantAccountMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "租户不存在: " + id);
        }
        tenantAccountMapper.deleteById(id);
        evictTenantStateCache(id);
    }

    private void assertPlatformTenant() {
        Optional<AuthSubject> subjectOpt = AuthContextHelper.currentSubject();
        if (subjectOpt.isPresent()) {
            Long subjectTenant = subjectOpt.get().tenantId();
            if (subjectTenant != null && !Long.valueOf(PLATFORM_DEFAULT_TENANT_ID).equals(subjectTenant)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "多租户主档治理仅限平台级租户（租户 0）操作");
            }
            return;
        }
        Long explicitTenant = TenantContext.getExplicitTenantId();
        if (explicitTenant != null && !Long.valueOf(PLATFORM_DEFAULT_TENANT_ID).equals(explicitTenant)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "多租户主档治理仅限平台级租户（租户 0）操作");
        }
    }

    private void evictTenantStateCache(Long tenantId) {
        if (tenantId == null || cacheServiceProvider == null) {
            return;
        }
        MultiLevelCacheService cache = cacheServiceProvider.getIfAvailable();
        if (cache != null) {
            String key = DefaultTenantLifecycleAdapter.TENANT_STATE_CACHE_PREFIX + tenantId;
            AfterCommitExecutor.runAfterCommit(() -> cache.evict(key));
        }
    }

    private TenantSummary toSummary(TenantAccountEntity entity) {
        return toSummary(entity, null);
    }

    private TenantSummary toSummary(TenantAccountEntity entity, TenantLifecycleSeam.BootstrapResult bootstrapAdmin) {
        return new TenantSummary(
                entity.getId(),
                entity.getTenantCode(),
                entity.getTenantName(),
                entity.getContactName(),
                entity.getContactPhone(),
                entity.getStatus(),
                entity.getPackageTier(),
                entity.getPackageId(),
                entity.getMaxUsers(),
                entity.getExpireAt(),
                entity.getCreatedAt(),
                bootstrapAdmin
        );
    }

    private boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    /**
     * 登录页公开有效租户下拉选项（绝不包含联系人/电话等敏感字段）。
     */
    public record PublicTenantOption(Long id, String tenantCode, String tenantName) {
    }

    /**
     * 租户展示视图模型。
     */
    public record TenantSummary(
            Long id,
            String tenantCode,
            String tenantName,
            String contactName,
            @Sensitive(value = SensitiveStrategy.PHONE, bypassRoles = {"SUPER_ADMIN"}) String contactPhone,
            String status,
            String packageTier,
            Long packageId,
            Integer maxUsers,
            LocalDateTime expireAt,
            LocalDateTime createdAt,
            TenantLifecycleSeam.BootstrapResult bootstrapAdmin
    ) {
        /** 向后兼容的 10 参数构造器。 */
        public TenantSummary(Long id, String tenantCode, String tenantName, String contactName, String contactPhone,
                             String status, String packageTier, Integer maxUsers,
                             LocalDateTime expireAt, LocalDateTime createdAt) {
            this(id, tenantCode, tenantName, contactName, contactPhone, status,
                    packageTier, null, maxUsers, expireAt, createdAt, null);
        }
    }

    /**
     * 租户保存命令模型（支持可选套餐绑定与新建租户初始管理员自定义）。
     */
    public record SaveTenantCommand(
            String tenantCode,
            String tenantName,
            String contactName,
            String contactPhone,
            String status,
            String packageTier,
            Long packageId,
            Integer maxUsers,
            LocalDateTime expireAt,
            String adminUsername,
            String adminPassword
    ) {
        /** 向后兼容的 8 参数构造器。 */
        public SaveTenantCommand(String tenantCode, String tenantName, String contactName, String contactPhone,
                                 String status, String packageTier, Integer maxUsers, LocalDateTime expireAt) {
            this(tenantCode, tenantName, contactName, contactPhone, status,
                    packageTier, null, maxUsers, expireAt, null, null);
        }
    }
}
