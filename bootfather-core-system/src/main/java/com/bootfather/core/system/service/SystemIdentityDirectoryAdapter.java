package com.bootfather.core.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.system.domain.IamAuditLogEntity;
import com.bootfather.core.system.domain.IamDepartmentEntity;
import com.bootfather.core.system.domain.IamLoginRecordEntity;
import com.bootfather.core.system.domain.IamPermissionEntity;
import com.bootfather.core.system.domain.IamRoleDeptEntity;
import com.bootfather.core.system.domain.IamRoleEntity;
import com.bootfather.core.system.domain.IamRolePermissionEntity;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.domain.IamUserRoleEntity;
import com.bootfather.core.system.mapper.IamAuditLogMapper;
import com.bootfather.core.system.mapper.IamDepartmentMapper;
import com.bootfather.core.system.mapper.IamLoginRecordMapper;
import com.bootfather.core.system.mapper.IamPermissionMapper;
import com.bootfather.core.system.mapper.IamRoleDeptMapper;
import com.bootfather.core.system.mapper.IamRoleMapper;
import com.bootfather.core.system.mapper.IamRolePermissionMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import com.bootfather.core.system.mapper.IamUserRoleMapper;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * {@link IdentityDirectorySeam} 的系统目录默认实现，为认证模块提供账号凭证、RBAC 权限树、行级部门范围与审计落库能力。
 */
@Service
public class SystemIdentityDirectoryAdapter implements IdentityDirectorySeam {

    private final IamUserMapper userMapper;
    private final IamRoleMapper roleMapper;
    private final IamPermissionMapper permissionMapper;
    private final IamDepartmentMapper departmentMapper;
    private final IamUserRoleMapper userRoleMapper;
    private final IamRolePermissionMapper rolePermissionMapper;
    private final IamAuditLogMapper auditLogMapper;
    private final IamLoginRecordMapper loginRecordMapper;
    private final IamRoleDeptMapper roleDeptMapper;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;

    public SystemIdentityDirectoryAdapter(IamUserMapper userMapper,
                                          IamRoleMapper roleMapper,
                                          IamPermissionMapper permissionMapper,
                                          IamDepartmentMapper departmentMapper,
                                          IamUserRoleMapper userRoleMapper,
                                          IamRolePermissionMapper rolePermissionMapper,
                                          IamAuditLogMapper auditLogMapper,
                                          IamLoginRecordMapper loginRecordMapper) {
        this(userMapper, roleMapper, permissionMapper, departmentMapper, userRoleMapper,
                rolePermissionMapper, auditLogMapper, loginRecordMapper, null, null);
    }

    @Autowired
    public SystemIdentityDirectoryAdapter(IamUserMapper userMapper,
                                          IamRoleMapper roleMapper,
                                          IamPermissionMapper permissionMapper,
                                          IamDepartmentMapper departmentMapper,
                                          IamUserRoleMapper userRoleMapper,
                                          IamRolePermissionMapper rolePermissionMapper,
                                          IamAuditLogMapper auditLogMapper,
                                          IamLoginRecordMapper loginRecordMapper,
                                          IamRoleDeptMapper roleDeptMapper,
                                          ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.permissionMapper = permissionMapper;
        this.departmentMapper = departmentMapper;
        this.userRoleMapper = userRoleMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.auditLogMapper = auditLogMapper;
        this.loginRecordMapper = loginRecordMapper;
        this.roleDeptMapper = roleDeptMapper;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
    }

    @Override
    public Optional<UserCredential> findUserByUsername(String username, Long tenantId) {
        long safeTenant = tenantId == null ? 0L : tenantId;
        IamUserEntity entity = userMapper.selectOne(new LambdaQueryWrapper<IamUserEntity>()
                .eq(IamUserEntity::getUsername, username)
                .eq(IamUserEntity::getTenantId, safeTenant)
                .last("LIMIT 1"));
        return Optional.ofNullable(entity).map(this::toCredential);
    }

    @Override
    public Optional<UserCredential> findUserById(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return runIgnoringTenant(() -> Optional.ofNullable(userMapper.selectById(userId)).map(this::toCredential));
    }

    @Override
    public Optional<String> findDisplayNameById(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return runIgnoringTenant(() -> Optional.ofNullable(userMapper.selectById(userId))
                .map(IamUserEntity::getDisplayName)
                .filter(name -> name != null && !name.isBlank()));
    }

    @Override
    public Optional<AuthSubject> loadSubjectByUserId(Long userId) {
        Optional<UserCredential> credOpt = findUserById(userId);
        if (credOpt.isEmpty() || !credOpt.get().active()) {
            return Optional.empty();
        }
        UserCredential cred = credOpt.get();
        long ownTenant = cred.tenantId() == null ? 0L : cred.tenantId();
        return runAsTenant(ownTenant, () -> {
            List<String> roles = loadRoleCodes(cred.userId());
            List<String> permissions = loadPermissionCodes(cred.userId());
            DataScopeLevel dataScope = resolveDataScope(cred.userId());
            Set<Long> accessibleDepts = resolveAccessibleDepartmentIds(cred.userId(), cred.departmentId(), dataScope);
            return Optional.of(new AuthSubject(
                    cred.userId(),
                    cred.username(),
                    cred.displayName(),
                    cred.tenantId(),
                    cred.departmentId(),
                    accessibleDepts,
                    roles,
                    permissions,
                    dataScope,
                    "WEB",
                    cred.email() == null ? "" : cred.email()
            ));
        });
    }

    @Override
    public List<String> loadRoleCodes(Long userId) {
        return runIgnoringTenant(() -> {
            List<IamRoleEntity> roles = loadActiveRoles(userId);
            return roles.stream().map(IamRoleEntity::getRoleCode).distinct().toList();
        });
    }

    @Override
    public List<String> loadPermissionCodes(Long userId) {
        return runIgnoringTenant(() -> {
            List<IamRoleEntity> roles = loadActiveRoles(userId);
            if (roles.isEmpty()) {
                return Collections.emptyList();
            }
            IamUserEntity user = userMapper.selectById(userId);
            long tenantId = user != null && user.getTenantId() != null ? user.getTenantId() : 0L;
            Optional<Set<Long>> packageAllowedIds = resolveTenantPackagePermissionBoundary(tenantId);

            // 仅平台租户 0 且持有平台 SUPER_ADMIN 角色时自动继承全量活跃权限，防止子租户伪造同名角色越权
            boolean isPlatformSuperAdmin = tenantId == 0L && roles.stream()
                    .anyMatch(r -> "SUPER_ADMIN".equalsIgnoreCase(r.getRoleCode())
                            && (r.getTenantId() == null || Long.valueOf(0L).equals(r.getTenantId())));
            if (isPlatformSuperAdmin) {
                return permissionMapper.selectList(new LambdaQueryWrapper<IamPermissionEntity>()
                                .eq(IamPermissionEntity::getStatus, "ACTIVE"))
                        .stream()
                        .filter(p -> packageAllowedIds.isEmpty() || packageAllowedIds.get().contains(p.getId()))
                        .map(IamPermissionEntity::getPermCode)
                        .filter(code -> code != null && !code.isBlank())
                        .distinct()
                        .toList();
            }
            List<Long> roleIds = roles.stream().map(IamRoleEntity::getId).toList();
            List<Long> permIds = rolePermissionMapper.selectList(
                            new LambdaQueryWrapper<IamRolePermissionEntity>()
                                    .in(IamRolePermissionEntity::getRoleId, roleIds))
                    .stream()
                    .map(IamRolePermissionEntity::getPermissionId)
                    .distinct()
                    .filter(pid -> packageAllowedIds.isEmpty() || packageAllowedIds.get().contains(pid))
                    .toList();
            if (permIds.isEmpty()) {
                return Collections.emptyList();
            }
            return permissionMapper.selectList(new LambdaQueryWrapper<IamPermissionEntity>()
                            .in(IamPermissionEntity::getId, permIds)
                            .eq(IamPermissionEntity::getStatus, "ACTIVE"))
                    .stream()
                    .map(IamPermissionEntity::getPermCode)
                    .filter(code -> code != null && !code.isBlank())
                    .filter(code -> tenantId == 0L || !code.startsWith("tenant:manage:"))
                    .distinct()
                    .toList();
        });
    }

    @Override
    public DataScopeLevel resolveDataScope(Long userId) {
        return runIgnoringTenant(() -> {
            IamUserEntity user = userMapper.selectById(userId);
            long tenantId = user != null && user.getTenantId() != null ? user.getTenantId() : 0L;
            List<IamRoleEntity> roles = loadActiveRoles(userId);
            DataScopeLevel result = DataScopeLevel.SELF_ONLY;
            for (IamRoleEntity role : roles) {
                if (tenantId == 0L && "SUPER_ADMIN".equalsIgnoreCase(role.getRoleCode())
                        && (role.getTenantId() == null || Long.valueOf(0L).equals(role.getTenantId()))) {
                    return DataScopeLevel.ALL;
                }
                if (role.getDataScope() != null) {
                    try {
                        result = DataScopeLevel.widest(result, DataScopeLevel.valueOf(role.getDataScope()));
                    } catch (IllegalArgumentException ignored) {
                        // 忽略未知历史值，维持最小权限原则
                    }
                }
            }
            return result;
        });
    }

    @Override
    public Set<Long> getCustomDepartmentIds(Long userId) {
        if (roleDeptMapper == null || userId == null) {
            return Collections.emptySet();
        }
        return runIgnoringTenant(() -> {
            List<Long> customRoleIds = loadActiveRoles(userId).stream()
                    .filter(r -> DataScopeLevel.CUSTOM.name().equalsIgnoreCase(r.getDataScope()))
                    .map(IamRoleEntity::getId)
                    .toList();
            if (customRoleIds.isEmpty()) {
                return Collections.emptySet();
            }
            return roleDeptMapper.selectList(new LambdaQueryWrapper<IamRoleDeptEntity>()
                            .in(IamRoleDeptEntity::getRoleId, customRoleIds))
                    .stream()
                    .map(IamRoleDeptEntity::getDepartmentId)
                    .filter(id -> id != null)
                    .collect(Collectors.toSet());
        });
    }

    @Override
    public Set<Long> resolveAccessibleDepartmentIds(Long userId, Long departmentId, DataScopeLevel dataScope) {
        IamUserEntity user = userId != null ? runIgnoringTenant(() -> userMapper.selectById(userId)) : null;
        long ownTenant = user != null && user.getTenantId() != null ? user.getTenantId() : 0L;
        return runAsTenant(ownTenant, () -> {
            if (dataScope == DataScopeLevel.ALL || dataScope == DataScopeLevel.SELF_ONLY) {
                return resolveAccessibleDepartmentIds(departmentId, dataScope);
            }
            List<IamRoleEntity> roles = runIgnoringTenant(() -> loadActiveRoles(userId));
            if (roles.isEmpty()) {
                return resolveAccessibleDepartmentIds(departmentId, dataScope);
            }
            Set<Long> merged = new HashSet<>();
            boolean matchedAnyRoleScope = false;
            for (IamRoleEntity role : roles) {
                if (role.getDataScope() == null) {
                    continue;
                }
                DataScopeLevel level;
                try {
                    level = DataScopeLevel.valueOf(role.getDataScope());
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                matchedAnyRoleScope = true;
                if (level == DataScopeLevel.ALL) {
                    return resolveAccessibleDepartmentIds(departmentId, DataScopeLevel.ALL);
                }
                if (level == DataScopeLevel.CUSTOM) {
                    merged.addAll(getCustomDepartmentIds(userId));
                } else if (level == DataScopeLevel.DEPT_AND_CHILDREN || level == DataScopeLevel.DEPT_ONLY) {
                    merged.addAll(resolveAccessibleDepartmentIds(departmentId, level));
                }
                // 注意：当用户同时拥有 SELF_ONLY 与 CUSTOM 角色时，SELF_ONLY 仅授予本人行可见，
                // 严禁将其所在整个部门 departmentId 注入部门级集合导致水平越权查看同部门全部同事。
            }
            return matchedAnyRoleScope ? merged : resolveAccessibleDepartmentIds(departmentId, dataScope);
        });
    }

    @Override
    public Set<Long> resolveAccessibleDepartmentIds(Long departmentId, DataScopeLevel dataScope) {
        if (dataScope == DataScopeLevel.ALL) {
            return departmentMapper.selectList(new LambdaQueryWrapper<IamDepartmentEntity>()
                            .eq(IamDepartmentEntity::getStatus, "ACTIVE"))
                    .stream()
                    .map(IamDepartmentEntity::getId)
                    .collect(Collectors.toSet());
        }
        if (dataScope == DataScopeLevel.CUSTOM || departmentId == null) {
            return Collections.emptySet();
        }
        if (dataScope == DataScopeLevel.DEPT_ONLY || dataScope == DataScopeLevel.SELF_ONLY) {
            return Set.of(departmentId);
        }
        Set<Long> ids = new HashSet<>();
        ids.add(departmentId);
        // 通过物化路径 ancestors 前缀匹配所有子部门（避免递归查询且双库通用）
        String token = "," + departmentId + ",";
        List<IamDepartmentEntity> all = departmentMapper.selectList(
                new LambdaQueryWrapper<IamDepartmentEntity>().eq(IamDepartmentEntity::getStatus, "ACTIVE"));
        for (IamDepartmentEntity dept : all) {
            String ancestors = dept.getAncestors();
            if (ancestors != null && (ancestors.endsWith("," + departmentId)
                    || ancestors.contains(token)
                    || ancestors.equals(String.valueOf(departmentId)))) {
                ids.add(dept.getId());
            }
        }
        return ids;
    }

    @Override
    public void recordLoginAttempt(LoginAuditEvent event) {
        IamLoginRecordEntity record = new IamLoginRecordEntity();
        record.setTenantId(event.tenantId() == null ? 0L : event.tenantId());
        record.setUsername(truncate(event.username(), 64));
        record.setDeviceType(truncate(event.deviceType(), 32));
        record.setClientIp(truncate(event.clientIp(), 64));
        record.setUserAgent(truncate(event.userAgent(), 255));
        record.setBrowser(truncate(event.browser(), 64));
        record.setOsName(truncate(event.osName(), 64));
        record.setSuccess(event.success() ? 1 : 0);
        record.setMessage(truncate(event.message(), 255));
        record.setCreatedAt(LocalDateTime.now());
        loginRecordMapper.insert(record);
    }

    @Override
    public void recordOperationAudit(OperationAuditEvent event) {
        IamAuditLogEntity log = new IamAuditLogEntity();
        log.setTenantId(event.tenantId() == null ? 0L : event.tenantId());
        log.setOperatorId(event.operatorId());
        log.setOperatorName(truncate(event.operatorName(), 64));
        log.setModule(truncate(event.module(), 64));
        log.setAction(truncate(event.action(), 64));
        log.setHttpMethod(truncate(event.httpMethod(), 16));
        log.setRequestPath(truncate(event.requestPath(), 255));
        log.setClientIp(truncate(event.clientIp(), 64));
        log.setSuccess(event.success() ? 1 : 0);
        log.setDurationMs(Math.max(0L, event.durationMs()));
        log.setDetail(truncate(event.detail(), 500));
        log.setCreatedAt(LocalDateTime.now());
        auditLogMapper.insert(log);
    }

    @Override
    public void updatePasswordHash(Long userId, String newPasswordHash) {
        runIgnoringTenant(() -> {
            IamUserEntity entity = userMapper.selectById(userId);
            if (entity != null) {
                entity.setPasswordHash(newPasswordHash);
                userMapper.updateById(entity);
            }
            return null;
        });
    }

    @Override
    public void updateOwnProfile(Long userId, String displayName, String email) {
        runIgnoringTenant(() -> {
            IamUserEntity entity = userMapper.selectById(userId);
            if (entity != null) {
                entity.setDisplayName(displayName);
                if (email != null && !email.contains("*")) {
                    entity.setEmail(email.trim());
                }
                userMapper.updateById(entity);
            }
            return null;
        });
    }

    private <T> T runIgnoringTenant(Supplier<T> action) {
        TenantLifecycleSeam seam = tenantLifecycleProvider != null
                ? tenantLifecycleProvider.getIfAvailable() : null;
        if (seam == null) {
            return action.get();
        }
        AtomicBoolean invoked = new AtomicBoolean(false);
        T result = seam.executeIgnoringTenant(() -> {
            invoked.set(true);
            return action.get();
        });
        return invoked.get() ? result : action.get();
    }

    private <T> T runAsTenant(Long tenantId, Supplier<T> action) {
        TenantLifecycleSeam seam = tenantLifecycleProvider != null
                ? tenantLifecycleProvider.getIfAvailable() : null;
        if (seam == null) {
            return action.get();
        }
        AtomicBoolean invoked = new AtomicBoolean(false);
        T result = seam.executeAsTenant(tenantId, () -> {
            invoked.set(true);
            return action.get();
        });
        return invoked.get() ? result : action.get();
    }

    private Optional<Set<Long>> resolveTenantPackagePermissionBoundary(Long tenantId) {
        if (tenantId == null || tenantId <= 0L || tenantLifecycleProvider == null) {
            return Optional.empty();
        }
        TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
        if (seam == null) {
            return Optional.empty();
        }
        return seam.getPackagePermissionIds(tenantId).map(HashSet::new);
    }

    private List<IamRoleEntity> loadActiveRoles(Long userId) {
        List<Long> roleIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<IamUserRoleEntity>().eq(IamUserRoleEntity::getUserId, userId))
                .stream()
                .map(IamUserRoleEntity::getRoleId)
                .distinct()
                .toList();
        if (roleIds.isEmpty()) {
            return Collections.emptyList();
        }
        return roleMapper.selectList(new LambdaQueryWrapper<IamRoleEntity>()
                .in(IamRoleEntity::getId, roleIds)
                .eq(IamRoleEntity::getStatus, "ACTIVE"));
    }

    private UserCredential toCredential(IamUserEntity entity) {
        return new UserCredential(
                entity.getId(),
                entity.getUsername(),
                entity.getPasswordHash(),
                entity.getDisplayName(),
                entity.getTenantId(),
                entity.getDepartmentId(),
                "ACTIVE".equalsIgnoreCase(entity.getStatus()),
                entity.getEmail() == null ? "" : entity.getEmail()
        );
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }
}
