package com.bootfather.core.system.service;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.PasswordPolicyValidator;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.system.domain.IamDepartmentEntity;
import com.bootfather.core.system.domain.IamPermissionEntity;
import com.bootfather.core.system.domain.IamRoleEntity;
import com.bootfather.core.system.domain.IamRolePermissionEntity;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.domain.IamUserRoleEntity;
import com.bootfather.core.system.mapper.IamDepartmentMapper;
import com.bootfather.core.system.mapper.IamPermissionMapper;
import com.bootfather.core.system.mapper.IamRoleMapper;
import com.bootfather.core.system.mapper.IamRolePermissionMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import com.bootfather.core.system.mapper.IamUserRoleMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link TenantLifecycleSeam.TenantBootstrapCallback} 的系统 IAM 默认实现。
 *
 * <p>新建租户时在目标租户隔离上下文内自动创建总部根部门（{@code HQ}）、{@code TENANT_ADMIN} 角色
 * （权限严格受限于所选套餐边界）与初始租户管理员账号（SM3 加盐口令）；套餐权限缩减时自动回收超范围角色授权。</p>
 */
@Service
public class SystemTenantBootstrapAdapter implements TenantLifecycleSeam.TenantBootstrapCallback {

    private static final String DEFAULT_TENANT_ADMIN_PASSWORD = "Tenant@2026!";

    private final IamDepartmentMapper departmentMapper;
    private final IamRoleMapper roleMapper;
    private final IamPermissionMapper permissionMapper;
    private final IamRolePermissionMapper rolePermissionMapper;
    private final IamUserMapper userMapper;
    private final IamUserRoleMapper userRoleMapper;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider;

    public SystemTenantBootstrapAdapter(IamDepartmentMapper departmentMapper,
                                        IamRoleMapper roleMapper,
                                        IamPermissionMapper permissionMapper,
                                        IamRolePermissionMapper rolePermissionMapper,
                                        IamUserMapper userMapper,
                                        IamUserRoleMapper userRoleMapper,
                                        ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this(departmentMapper, roleMapper, permissionMapper, rolePermissionMapper,
                userMapper, userRoleMapper, tenantLifecycleProvider, null, null);
    }

    public SystemTenantBootstrapAdapter(IamDepartmentMapper departmentMapper,
                                        IamRoleMapper roleMapper,
                                        IamPermissionMapper permissionMapper,
                                        IamRolePermissionMapper rolePermissionMapper,
                                        IamUserMapper userMapper,
                                        IamUserRoleMapper userRoleMapper,
                                        ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                                        ObjectProvider<PasswordPolicyValidator> passwordPolicyValidatorProvider) {
        this(departmentMapper, roleMapper, permissionMapper, rolePermissionMapper,
                userMapper, userRoleMapper, tenantLifecycleProvider, passwordPolicyValidatorProvider, null);
    }

    @Autowired
    public SystemTenantBootstrapAdapter(IamDepartmentMapper departmentMapper,
                                        IamRoleMapper roleMapper,
                                        IamPermissionMapper permissionMapper,
                                        IamRolePermissionMapper rolePermissionMapper,
                                        IamUserMapper userMapper,
                                        IamUserRoleMapper userRoleMapper,
                                        ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                                        ObjectProvider<PasswordPolicyValidator> passwordPolicyValidatorProvider,
                                        ObjectProvider<IdentityDirectorySeam> identityDirectoryProvider) {
        this.departmentMapper = departmentMapper;
        this.roleMapper = roleMapper;
        this.permissionMapper = permissionMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
        this.passwordPolicyValidator = passwordPolicyValidatorProvider != null
                ? passwordPolicyValidatorProvider.getIfAvailable() : null;
        this.identityDirectoryProvider = identityDirectoryProvider;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TenantLifecycleSeam.BootstrapResult provisionTenantAdmin(Long tenantId,
                                                                    String tenantCode,
                                                                    String tenantName,
                                                                    String adminUsername,
                                                                    String adminPassword,
                                                                    List<Long> permissionIds) {
        return runInTenantContext(tenantId, () -> {
            String safeCode = (tenantCode == null || tenantCode.isBlank())
                    ? "tenant" : tenantCode.trim().toLowerCase(Locale.ROOT);
            String safeName = (tenantName == null || tenantName.isBlank()) ? safeCode : tenantName.trim();

            // 先于任何落库校验初始账号与强口令，防止无效输入写入半残数据
            String resolvedUsername = (adminUsername == null || adminUsername.isBlank())
                    ? truncate(safeCode, 58) + "_admin" : adminUsername.trim();
            if (resolvedUsername.length() > 64) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "初始管理员账号长度不能超过 64 位");
            }
            String resolvedPassword;
            if (adminPassword != null && !adminPassword.isBlank()) {
                resolvedPassword = adminPassword.trim();
                if (passwordPolicyValidator != null) {
                    passwordPolicyValidator.validateOrThrow(resolvedPassword);
                }
            } else {
                resolvedPassword = DEFAULT_TENANT_ADMIN_PASSWORD;
            }

            // 1. 幂等初始化租户根部门 HQ
            List<IamDepartmentEntity> existingDepts = departmentMapper.selectList(
                    new LambdaQueryWrapper<IamDepartmentEntity>()
                            .eq(IamDepartmentEntity::getTenantId, tenantId)
                            .eq(IamDepartmentEntity::getDeptCode, "HQ"));
            IamDepartmentEntity rootDept = (existingDepts != null && !existingDepts.isEmpty())
                    ? existingDepts.get(0) : null;
            if (rootDept == null) {
                rootDept = new IamDepartmentEntity();
                rootDept.setTenantId(tenantId);
                rootDept.setParentId(0L);
                rootDept.setAncestors("0");
                rootDept.setDeptCode("HQ");
                rootDept.setDeptName(truncate(safeName + "总部", 128));
                rootDept.setLeaderName(truncate(safeName + "管理员", 64));
                rootDept.setSortOrder(1);
                rootDept.setStatus("ACTIVE");
                departmentMapper.insert(rootDept);
            }

            // 2. 幂等初始化租户管理员角色 TENANT_ADMIN
            List<IamRoleEntity> existingRoles = roleMapper.selectList(
                    new LambdaQueryWrapper<IamRoleEntity>()
                            .eq(IamRoleEntity::getTenantId, tenantId)
                            .eq(IamRoleEntity::getRoleCode, "TENANT_ADMIN"));
            IamRoleEntity adminRole = (existingRoles != null && !existingRoles.isEmpty())
                    ? existingRoles.get(0) : null;
            boolean createdNewRole = false;
            if (adminRole == null) {
                adminRole = new IamRoleEntity();
                adminRole.setTenantId(tenantId);
                adminRole.setRoleCode("TENANT_ADMIN");
                adminRole.setRoleName("租户管理员");
                adminRole.setDataScope(DataScopeLevel.ALL.name());
                adminRole.setStatus("ACTIVE");
                adminRole.setDescription("新建租户自动初始化的租户管理员角色");
                roleMapper.insert(adminRole);
                createdNewRole = true;
            }

            // 3. 绑定套餐允许的权限范围（仅首次创建角色时初始化）
            if (createdNewRole) {
                List<Long> grantIds = resolveInitialGrantPermissionIds(permissionIds);
                for (Long permId : grantIds) {
                    IamRolePermissionEntity rp = new IamRolePermissionEntity();
                    rp.setTenantId(tenantId);
                    rp.setRoleId(adminRole.getId());
                    rp.setPermissionId(permId);
                    rolePermissionMapper.insert(rp);
                }
            }

            // 4. 幂等初始化租户管理员账号（SM3 加盐口令）并绑定角色
            List<IamUserEntity> existingUsers = userMapper.selectList(
                    new LambdaQueryWrapper<IamUserEntity>()
                            .eq(IamUserEntity::getTenantId, tenantId)
                            .eq(IamUserEntity::getUsername, resolvedUsername));
            IamUserEntity adminUser = (existingUsers != null && !existingUsers.isEmpty())
                    ? existingUsers.get(0) : null;
            if (adminUser == null) {
                adminUser = new IamUserEntity();
                adminUser.setTenantId(tenantId);
                adminUser.setUsername(resolvedUsername);
                adminUser.setPasswordHash(SmCryptoToolkit.hashPassword(resolvedPassword));
                adminUser.setDisplayName(truncate(safeName + "管理员", 64));
                String localPart = truncate(resolvedUsername, 60);
                String domainPart = truncate(safeCode.replaceAll("[^a-z0-9-]", ""), 50);
                if (domainPart.isBlank()) {
                    domainPart = "tenant";
                }
                adminUser.setEmail(truncate(localPart + "@" + domainPart + ".local", 128));
                adminUser.setDepartmentId(rootDept.getId());
                adminUser.setStatus("ACTIVE");
                userMapper.insert(adminUser);

                IamUserRoleEntity ur = new IamUserRoleEntity();
                ur.setTenantId(tenantId);
                ur.setUserId(adminUser.getId());
                ur.setRoleId(adminRole.getId());
                userRoleMapper.insert(ur);
            }

            return new TenantLifecycleSeam.BootstrapResult(
                    rootDept.getId(),
                    adminRole.getId(),
                    adminUser.getId(),
                    resolvedUsername,
                    resolvedPassword
            );
        });
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncTenantPackagePermissions(Long tenantId, List<Long> allowedPermissionIds) {
        if (tenantId == null || tenantId <= 0L) {
            return;
        }
        runInTenantContext(tenantId, () -> {
            List<Long> roleIds = roleMapper.selectList(new LambdaQueryWrapper<IamRoleEntity>()
                            .eq(IamRoleEntity::getTenantId, tenantId))
                    .stream()
                    .map(IamRoleEntity::getId)
                    .toList();
            if (roleIds.isEmpty()) {
                return null;
            }
            Set<Long> allowedSet = allowedPermissionIds == null
                    ? Set.of()
                    : new HashSet<>(allowedPermissionIds);
            if (allowedSet.isEmpty()) {
                rolePermissionMapper.delete(new LambdaQueryWrapper<IamRolePermissionEntity>()
                        .in(IamRolePermissionEntity::getRoleId, roleIds));
            } else {
                rolePermissionMapper.delete(new LambdaQueryWrapper<IamRolePermissionEntity>()
                        .in(IamRolePermissionEntity::getRoleId, roleIds)
                        .notIn(IamRolePermissionEntity::getPermissionId, allowedSet));
            }
            return null;
        });
        // 套餐权限缩减事务提交后同步刷新该租户在线会话 AuthSubject.permissions，消除导航菜单与权限子集检查滞后
        AfterCommitExecutor.runAfterCommit(() -> refreshTenantOnlineSessionsSafely(tenantId));
    }

    private void refreshTenantOnlineSessionsSafely(Long tenantId) {
        IdentityDirectorySeam directory = identityDirectoryProvider == null
                ? null : identityDirectoryProvider.getIfAvailable();
        if (directory == null || tenantId == null) {
            return;
        }
        try {
            int offset = 0;
            final int batchSize = 500;
            while (true) {
                // 使用 sortType=true 正序分页，与 RedissonSaTokenDao 早停 SCAN 对齐，避免漏刷后续会话
                List<String> sessionIds = StpUtil.searchSessionId("", offset, batchSize, true);
                if (sessionIds == null || sessionIds.isEmpty()) {
                    break;
                }
                for (String sid : sessionIds) {
                    SaSession session = StpUtil.getSessionBySessionId(sid);
                    if (session == null) {
                        continue;
                    }
                    Object raw = session.get(AuthContextHelper.SESSION_SUBJECT_KEY);
                    if (raw instanceof AuthSubject sub && sub.userId() != null
                            && Objects.equals(tenantId, sub.tenantId())) {
                        runInTenantContext(tenantId, () -> {
                            directory.loadSubjectByUserId(sub.userId(), sub.deviceType()).ifPresentOrElse(
                                    fresh -> session.set(AuthContextHelper.SESSION_SUBJECT_KEY, fresh),
                                    () -> StpUtil.kickout(sub.userId()));
                            return null;
                        });
                    }
                }
                if (sessionIds.size() < batchSize) {
                    break;
                }
                offset += batchSize;
            }
        } catch (Exception ignored) {
            // 非 Web 单元测试环境下忽略 Sa-Token 上下文异常
        }
    }

    private String truncate(String raw, int maxLen) {
        if (raw == null || raw.length() <= maxLen) {
            return raw;
        }
        return raw.substring(0, maxLen);
    }

    private List<Long> resolveInitialGrantPermissionIds(List<Long> packagePermissionIds) {
        // 无论是否绑定套餐，子租户初始化时一律剥离平台租户 0 独占的 tenant:manage:* 权限
        Set<Long> platformOnlyIds = permissionMapper.selectList(new LambdaQueryWrapper<IamPermissionEntity>()
                        .likeRight(IamPermissionEntity::getPermCode, "tenant:manage:"))
                .stream()
                .map(IamPermissionEntity::getId)
                .filter(id -> id != null)
                .collect(java.util.stream.Collectors.toSet());
        if (packagePermissionIds != null) {
            return packagePermissionIds.stream()
                    .filter(id -> id != null && !platformOnlyIds.contains(id))
                    .distinct()
                    .toList();
        }
        return permissionMapper.selectList(new LambdaQueryWrapper<IamPermissionEntity>()
                        .eq(IamPermissionEntity::getStatus, "ACTIVE"))
                .stream()
                .filter(p -> p.getPermCode() == null || !p.getPermCode().startsWith("tenant:manage:"))
                .map(IamPermissionEntity::getId)
                .distinct()
                .toList();
    }

    private <T> T runInTenantContext(Long tenantId, java.util.function.Supplier<T> action) {
        TenantLifecycleSeam seam = tenantLifecycleProvider != null
                ? tenantLifecycleProvider.getIfAvailable()
                : null;
        if (seam != null) {
            return seam.executeAsTenant(tenantId, action);
        }
        return action.get();
    }
}
