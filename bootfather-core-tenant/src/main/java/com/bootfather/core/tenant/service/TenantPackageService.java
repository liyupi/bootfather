package com.bootfather.core.tenant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.DistributedLockService;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.core.tenant.domain.TenantAccountEntity;
import com.bootfather.core.tenant.domain.TenantPackageEntity;
import com.bootfather.core.tenant.mapper.TenantAccountMapper;
import com.bootfather.core.tenant.mapper.TenantPackageMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * SaaS 多租户菜单套餐治理服务（维护套餐权限边界并在套餐变更时联动裁剪已绑定租户的超范围权限）。
 */
@Service
public class TenantPackageService {

    private static final TypeReference<List<Long>> LONG_LIST_TYPE = new TypeReference<>() {
    };

    private final TenantPackageMapper packageMapper;
    private final TenantAccountMapper tenantAccountMapper;
    private final ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> bootstrapCallbackProvider;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<DistributedLockService> lockServiceProvider;
    private final TransactionTemplate transactionTemplate;

    public TenantPackageService(TenantPackageMapper packageMapper,
                                TenantAccountMapper tenantAccountMapper,
                                ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> bootstrapCallbackProvider,
                                ObjectProvider<ObjectMapper> objectMapperProvider) {
        this(packageMapper, tenantAccountMapper, bootstrapCallbackProvider, objectMapperProvider, null, null);
    }

    @Autowired
    public TenantPackageService(TenantPackageMapper packageMapper,
                                TenantAccountMapper tenantAccountMapper,
                                ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> bootstrapCallbackProvider,
                                ObjectProvider<ObjectMapper> objectMapperProvider,
                                ObjectProvider<DistributedLockService> lockServiceProvider,
                                ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this.packageMapper = packageMapper;
        this.tenantAccountMapper = tenantAccountMapper;
        this.bootstrapCallbackProvider = bootstrapCallbackProvider;
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(ObjectMapper::new)
                : new ObjectMapper();
        this.lockServiceProvider = lockServiceProvider;
        PlatformTransactionManager txManager = txManagerProvider != null ? txManagerProvider.getIfAvailable() : null;
        this.transactionTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
    }

    /**
     * 查询全部租户功能套餐列表。
     *
     * @param keyword 可选编码/名称关键字
     * @param status  可选状态筛选
     * @return 套餐摘要列表
     */
    public List<TenantPackageSummary> listPackages(String keyword, String status) {
        assertPlatformTenant();
        LambdaQueryWrapper<TenantPackageEntity> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(TenantPackageEntity::getPackageCode, kw)
                    .or().like(TenantPackageEntity::getPackageName, kw));
        }
        if (status != null && !status.isBlank()) {
            wrapper.eq(TenantPackageEntity::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        wrapper.orderByAsc(TenantPackageEntity::getId);
        return packageMapper.selectList(wrapper).stream().map(this::toSummary).toList();
    }

    /**
     * 查询单个租户套餐详情。
     *
     * @param id 套餐主键
     * @return 套餐摘要
     */
    public TenantPackageSummary getPackage(Long id) {
        assertPlatformTenant();
        TenantPackageEntity entity = packageMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "租户套餐不存在: " + id);
        }
        return toSummary(entity);
    }

    /**
     * 根据套餐主键解析允许的权限 ID 列表（供 {@link TenantLifecycleSeam} 使用）。
     *
     * @param packageId 套餐主键
     * @return 权限 ID 列表
     */
    public Optional<List<Long>> findPermissionIdsByPackageId(Long packageId) {
        if (packageId == null) {
            return Optional.empty();
        }
        TenantPackageEntity entity = packageMapper.selectById(packageId);
        if (entity == null) {
            return Optional.empty();
        }
        return Optional.of(parsePermissionIds(entity.getPermissionIdsJson()));
    }

    /**
     * 创建新的 SaaS 租户套餐。
     *
     * @param command 创建参数
     * @return 新建套餐摘要
     */
    public TenantPackageSummary createPackage(SavePackageCommand command) {
        assertPlatformTenant();
        String normalizedCode = command.packageCode().trim().toUpperCase(Locale.ROOT);
        DistributedLockService lockService = lockServiceProvider != null ? lockServiceProvider.getIfAvailable() : null;
        java.util.function.Supplier<TenantPackageSummary> txAction = () -> transactionTemplate != null
                ? transactionTemplate.execute(status -> doCreatePackage(command, normalizedCode))
                : doCreatePackage(command, normalizedCode);
        if (lockService != null) {
            return lockService.executeWithLock(
                    "tenant:pkg:create:" + normalizedCode,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(30),
                    txAction);
        }
        return txAction.get();
    }

    private TenantPackageSummary doCreatePackage(SavePackageCommand command, String normalizedCode) {
        Long dup = packageMapper.selectCount(new LambdaQueryWrapper<TenantPackageEntity>()
                .eq(TenantPackageEntity::getPackageCode, normalizedCode));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "套餐编码已存在: " + normalizedCode);
        }
        List<Long> sanitizedPermIds = sanitizePermissionIds(command.permissionIds());
        TenantPackageEntity entity = new TenantPackageEntity();
        entity.setPackageCode(normalizedCode);
        entity.setPackageName(command.packageName().trim());
        entity.setPermissionIdsJson(serializePermissionIds(sanitizedPermIds));
        entity.setMaxUsersDefault(command.maxUsersDefault() == null || command.maxUsersDefault() <= 0
                ? 100 : command.maxUsersDefault());
        entity.setStatus(isBlank(command.status()) ? "ACTIVE" : command.status().trim().toUpperCase(Locale.ROOT));
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
        packageMapper.insert(entity);
        return toSummary(entity);
    }

    /**
     * 更新租户套餐配置；若权限集合发生变更，自动通知所有绑定该套餐的非平台租户回收超范围权限。
     *
     * @param id      套餐主键
     * @param command 更新参数
     * @return 更新后套餐摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public TenantPackageSummary updatePackage(Long id, SavePackageCommand command) {
        assertPlatformTenant();
        TenantPackageEntity entity = packageMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "租户套餐不存在: " + id);
        }
        if (!isBlank(command.packageName())) {
            entity.setPackageName(command.packageName().trim());
        }
        List<Long> updatedPermIds = null;
        if (command.permissionIds() != null) {
            updatedPermIds = sanitizePermissionIds(command.permissionIds());
            entity.setPermissionIdsJson(serializePermissionIds(updatedPermIds));
        }
        if (command.maxUsersDefault() != null && command.maxUsersDefault() > 0) {
            entity.setMaxUsersDefault(command.maxUsersDefault());
        }
        if (!isBlank(command.status())) {
            entity.setStatus(command.status().trim().toUpperCase(Locale.ROOT));
        }
        if (command.remark() != null) {
            entity.setRemark(command.remark().trim());
        }
        if (packageMapper.updateById(entity) == 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "租户套餐数据已被并发修改，请刷新后重试");
        }

        if (updatedPermIds != null) {
            notifyBoundTenantsPackageChanged(id, updatedPermIds);
        }
        return toSummary(entity);
    }

    /**
     * 逻辑删除租户套餐（若仍有租户绑定该套餐则拒绝删除）。
     *
     * @param id 套餐主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deletePackage(Long id) {
        assertPlatformTenant();
        TenantPackageEntity entity = packageMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "租户套餐不存在: " + id);
        }
        Long boundTenants = tenantAccountMapper.selectCount(new LambdaQueryWrapper<TenantAccountEntity>()
                .eq(TenantAccountEntity::getPackageId, id));
        if (boundTenants != null && boundTenants > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "仍有 " + boundTenants + " 个租户正在使用该套餐，请先切换租户套餐后再删除");
        }
        packageMapper.deleteById(id);
    }

    private void assertPlatformTenant() {
        Optional<AuthSubject> subjectOpt = AuthContextHelper.currentSubject();
        if (subjectOpt.isPresent()) {
            Long subjectTenant = subjectOpt.get().tenantId();
            if (subjectTenant != null && !Long.valueOf(0L).equals(subjectTenant)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "SaaS 租户套餐管理仅限平台级租户（租户 0）操作");
            }
            return;
        }
        Long explicitTenant = TenantContext.getExplicitTenantId();
        if (explicitTenant != null && !Long.valueOf(0L).equals(explicitTenant)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "SaaS 租户套餐管理仅限平台级租户（租户 0）操作");
        }
    }

    private void notifyBoundTenantsPackageChanged(Long packageId, List<Long> allowedPermIds) {
        TenantLifecycleSeam.TenantBootstrapCallback callback = bootstrapCallbackProvider != null
                ? bootstrapCallbackProvider.getIfAvailable()
                : null;
        if (callback == null) {
            return;
        }
        List<TenantAccountEntity> boundTenants = tenantAccountMapper.selectList(
                new LambdaQueryWrapper<TenantAccountEntity>().eq(TenantAccountEntity::getPackageId, packageId));
        for (TenantAccountEntity tenant : boundTenants) {
            if (tenant.getId() != null && tenant.getId() > 0L) {
                TenantContext.runAsTenant(tenant.getId(),
                        () -> callback.syncTenantPackagePermissions(tenant.getId(), allowedPermIds));
            }
        }
    }

    private TenantPackageSummary toSummary(TenantPackageEntity entity) {
        return new TenantPackageSummary(
                entity.getId(),
                entity.getPackageCode(),
                entity.getPackageName(),
                parsePermissionIds(entity.getPermissionIdsJson()),
                entity.getMaxUsersDefault(),
                entity.getStatus(),
                entity.getRemark(),
                entity.getCreatedAt()
        );
    }

    private List<Long> sanitizePermissionIds(List<Long> permissionIds) {
        if (permissionIds == null || permissionIds.isEmpty()) {
            return Collections.emptyList();
        }
        return permissionIds.stream().filter(id -> id != null && id > 0).distinct().sorted().toList();
    }

    private String serializePermissionIds(List<Long> permissionIds) {
        try {
            return objectMapper.writeValueAsString(permissionIds);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "序列化套餐权限列表失败", ex);
        }
    }

    private List<Long> parsePermissionIds(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            List<Long> ids = objectMapper.readValue(json, LONG_LIST_TYPE);
            return ids == null ? Collections.emptyList() : ids;
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    private boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    /**
     * 租户功能套餐展示视图。
     */
    public record TenantPackageSummary(
            Long id,
            String packageCode,
            String packageName,
            List<Long> permissionIds,
            Integer maxUsersDefault,
            String status,
            String remark,
            LocalDateTime createdAt
    ) {
    }

    /**
     * 租户功能套餐保存命令。
     */
    public record SavePackageCommand(
            String packageCode,
            String packageName,
            List<Long> permissionIds,
            Integer maxUsersDefault,
            String status,
            String remark
    ) {
    }
}
