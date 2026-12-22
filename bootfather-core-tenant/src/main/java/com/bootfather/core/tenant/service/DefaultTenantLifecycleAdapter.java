package com.bootfather.core.tenant.service;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.core.tenant.domain.TenantAccountEntity;
import com.bootfather.core.tenant.mapper.TenantAccountMapper;
import java.io.Serializable;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@link TenantLifecycleSeam} 的多租户模块默认实现（受 {@code bootfather.tenant.enabled=true} 开关控制）。
 *
 * <p>为何对租户状态快照启用 L1/L2 短时缓存（30s TTL + 变更立即集群广播失效）：
 * {@code TenantResolutionFilter} 会在每条请求上核验租户启用态与到期时间；缓存后高并发虚拟线程下零数据库连接打满风险，
 * 且管理员停用或修改租户时由 {@link TenantAccountService} 立即通过集群主题驱逐所有节点本地缓存。</p>
 */
public class DefaultTenantLifecycleAdapter implements TenantLifecycleSeam {

    public static final String TENANT_STATE_CACHE_PREFIX = "tenant:state:";
    private static final long PLATFORM_DEFAULT_TENANT_ID = 0L;
    private static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private final TenantAccountMapper tenantAccountMapper;
    private final TenantPackageService tenantPackageService;
    private final MultiLevelCacheService cacheService;

    public DefaultTenantLifecycleAdapter(TenantAccountMapper tenantAccountMapper,
                                         TenantPackageService tenantPackageService) {
        this(tenantAccountMapper, tenantPackageService, null);
    }

    public DefaultTenantLifecycleAdapter(TenantAccountMapper tenantAccountMapper,
                                         TenantPackageService tenantPackageService,
                                         MultiLevelCacheService cacheService) {
        this.tenantAccountMapper = tenantAccountMapper;
        this.tenantPackageService = tenantPackageService;
        this.cacheService = cacheService;
    }

    @Override
    public void assertTenantActive(Long tenantId) {
        long safeId = tenantId == null ? PLATFORM_DEFAULT_TENANT_ID : tenantId;
        TenantStateSnapshot snap = loadTenantState(safeId);
        if (!snap.exists()) {
            if (safeId == PLATFORM_DEFAULT_TENANT_ID) {
                return;
            }
            throw new BootFatherException(StandardErrorCode.TENANT_SUSPENDED, "租户不存在或已被删除: " + safeId);
        }
        if (!"ACTIVE".equalsIgnoreCase(snap.status())) {
            throw new BootFatherException(StandardErrorCode.TENANT_SUSPENDED,
                    "当前租户已被停用（状态=" + snap.status() + "），请联系平台管理员");
        }
        if (safeId != PLATFORM_DEFAULT_TENANT_ID
                && snap.expireAt() != null
                && !snap.expireAt().isAfter(LocalDateTime.now())) {
            throw new BootFatherException(StandardErrorCode.TENANT_SUSPENDED,
                    "当前租户授权已过期，请联系平台管理员续期");
        }
    }

    @Override
    public Optional<Integer> getMaxUsersQuota(Long tenantId) {
        long safeId = tenantId == null ? PLATFORM_DEFAULT_TENANT_ID : tenantId;
        TenantStateSnapshot snap = loadTenantState(safeId);
        if (!snap.exists() || snap.maxUsers() == null || snap.maxUsers() <= 0) {
            return Optional.empty();
        }
        return Optional.of(snap.maxUsers());
    }

    @Override
    public Optional<List<Long>> getPackagePermissionIds(Long tenantId) {
        long safeId = tenantId == null ? PLATFORM_DEFAULT_TENANT_ID : tenantId;
        if (safeId == PLATFORM_DEFAULT_TENANT_ID) {
            return Optional.empty();
        }
        TenantStateSnapshot snap = loadTenantState(safeId);
        if (!snap.exists() || snap.packageId() == null) {
            return Optional.empty();
        }
        return tenantPackageService.findPermissionIdsByPackageId(snap.packageId());
    }

    @Override
    public <T> T executeAsTenant(Long tenantId, Supplier<T> action) {
        return TenantContext.executeAsTenant(tenantId, action);
    }

    @Override
    public <T> T executeIgnoringTenant(Supplier<T> action) {
        return TenantContext.executeIgnoringTenant(action);
    }

    @Override
    public Optional<Long> currentExplicitTenantId() {
        return Optional.ofNullable(TenantContext.getExplicitTenantId());
    }

    private TenantStateSnapshot loadTenantState(long tenantId) {
        if (cacheService != null) {
            String key = TENANT_STATE_CACHE_PREFIX + tenantId;
            Optional<TenantStateSnapshot> cached = cacheService.get(key, TenantStateSnapshot.class);
            if (cached.isPresent()) {
                return cached.get();
            }
            TenantStateSnapshot loaded = fetchFromDb(tenantId);
            cacheService.put(key, loaded, CACHE_TTL);
            return loaded;
        }
        return fetchFromDb(tenantId);
    }

    private TenantStateSnapshot fetchFromDb(long tenantId) {
        TenantAccountEntity entity = tenantAccountMapper.selectById(tenantId);
        if (entity == null) {
            return new TenantStateSnapshot(false, "", null, null, null);
        }
        return new TenantStateSnapshot(
                true,
                entity.getStatus(),
                entity.getExpireAt(),
                entity.getMaxUsers(),
                entity.getPackageId()
        );
    }

    /** 租户状态轻量化缓存快照。 */
    public record TenantStateSnapshot(
            boolean exists,
            String status,
            LocalDateTime expireAt,
            Integer maxUsers,
            Long packageId
    ) implements Serializable {
    }
}
