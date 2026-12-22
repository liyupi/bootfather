package com.bootfather.core.system.service;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.system.domain.IamDepartmentEntity;
import com.bootfather.core.system.domain.IamPermissionEntity;
import com.bootfather.core.system.domain.IamRoleDeptEntity;
import com.bootfather.core.system.domain.IamRoleEntity;
import com.bootfather.core.system.domain.IamRolePermissionEntity;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.domain.IamUserRoleEntity;
import com.bootfather.core.system.mapper.IamDepartmentMapper;
import com.bootfather.core.system.mapper.IamPermissionMapper;
import com.bootfather.core.system.mapper.IamRoleDeptMapper;
import com.bootfather.core.system.mapper.IamRoleMapper;
import com.bootfather.core.system.mapper.IamRolePermissionMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import com.bootfather.core.system.mapper.IamUserRoleMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 角色、菜单权限与自定义数据权限部门分配管理服务（批量查询消除 N+1）。
 */
@Service
public class IamRoleService {

    private final IamRoleMapper roleMapper;
    private final IamRolePermissionMapper rolePermissionMapper;
    private final IdentityDirectorySeam identityDirectory;
    private final IamRoleDeptMapper roleDeptMapper;
    private final IamPermissionMapper permissionMapper;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;
    private final IamDepartmentMapper departmentMapper;
    private final IamUserRoleMapper userRoleMapper;
    private final IamUserMapper userMapper;

    public IamRoleService(IamRoleMapper roleMapper,
                          IamRolePermissionMapper rolePermissionMapper,
                          IdentityDirectorySeam identityDirectory) {
        this(roleMapper, rolePermissionMapper, identityDirectory, null, null, null, null, null, null);
    }

    public IamRoleService(IamRoleMapper roleMapper,
                          IamRolePermissionMapper rolePermissionMapper,
                          IdentityDirectorySeam identityDirectory,
                          IamRoleDeptMapper roleDeptMapper) {
        this(roleMapper, rolePermissionMapper, identityDirectory, roleDeptMapper, null, null, null, null, null);
    }

    public IamRoleService(IamRoleMapper roleMapper,
                          IamRolePermissionMapper rolePermissionMapper,
                          IdentityDirectorySeam identityDirectory,
                          IamRoleDeptMapper roleDeptMapper,
                          IamPermissionMapper permissionMapper,
                          ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this(roleMapper, rolePermissionMapper, identityDirectory, roleDeptMapper, permissionMapper,
                tenantLifecycleProvider, null, null, null);
    }

    public IamRoleService(IamRoleMapper roleMapper,
                          IamRolePermissionMapper rolePermissionMapper,
                          IdentityDirectorySeam identityDirectory,
                          IamRoleDeptMapper roleDeptMapper,
                          IamPermissionMapper permissionMapper,
                          ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                          IamDepartmentMapper departmentMapper,
                          IamUserRoleMapper userRoleMapper) {
        this(roleMapper, rolePermissionMapper, identityDirectory, roleDeptMapper, permissionMapper,
                tenantLifecycleProvider, departmentMapper, userRoleMapper, null);
    }

    @Autowired
    public IamRoleService(IamRoleMapper roleMapper,
                          IamRolePermissionMapper rolePermissionMapper,
                          IdentityDirectorySeam identityDirectory,
                          IamRoleDeptMapper roleDeptMapper,
                          IamPermissionMapper permissionMapper,
                          ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                          IamDepartmentMapper departmentMapper,
                          IamUserRoleMapper userRoleMapper,
                          IamUserMapper userMapper) {
        this.roleMapper = roleMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.identityDirectory = identityDirectory;
        this.roleDeptMapper = roleDeptMapper;
        this.permissionMapper = permissionMapper;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
        this.departmentMapper = departmentMapper;
        this.userRoleMapper = userRoleMapper;
        this.userMapper = userMapper;
    }

    public List<RoleSummary> listRoles() {
        List<IamRoleEntity> roles = roleMapper.selectList(
                new LambdaQueryWrapper<IamRoleEntity>().orderByAsc(IamRoleEntity::getId));
        if (roles.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> roleIds = roles.stream().map(IamRoleEntity::getId).filter(Objects::nonNull).toList();
        Map<Long, List<Long>> permIdsByRole = batchLoadPermissionIds(roleIds);
        Map<Long, List<Long>> customDeptsByRole = batchLoadCustomDeptIds(roleIds);
        return roles.stream()
                .map(r -> new RoleSummary(
                        r.getId(),
                        r.getRoleCode(),
                        r.getRoleName(),
                        r.getDataScope(),
                        r.getStatus(),
                        r.getDescription(),
                        permIdsByRole.getOrDefault(r.getId(), Collections.emptyList()),
                        customDeptsByRole.getOrDefault(r.getId(), Collections.emptyList())
                ))
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public RoleSummary createRole(SaveRoleCommand command) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        long targetTenantId = resolveTargetTenantId(operator);
        String normalizedCode = command.roleCode().trim().toUpperCase(Locale.ROOT);
        assertRoleCodeAllowed(operator, targetTenantId, normalizedCode);

        String resolvedScope = (command.dataScope() == null || command.dataScope().isBlank())
                ? "SELF_ONLY" : command.dataScope().trim().toUpperCase(Locale.ROOT);
        assertDataScopeAllowed(operator, resolvedScope);
        String resolvedStatus = validateRoleStatus(command.status(), "ACTIVE");
        validateRolePermissions(operator, targetTenantId, command.permissionIds());
        validateCustomDeptIds(operator, targetTenantId, resolvedScope, command.customDeptIds());

        Long count = roleMapper.selectCount(new LambdaQueryWrapper<IamRoleEntity>()
                .eq(IamRoleEntity::getRoleCode, normalizedCode)
                .eq(IamRoleEntity::getTenantId, targetTenantId));
        if (count != null && count > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "角色编码已存在: " + normalizedCode);
        }
        IamRoleEntity role = new IamRoleEntity();
        role.setTenantId(targetTenantId);
        role.setRoleCode(normalizedCode);
        role.setRoleName(command.roleName().trim());
        role.setDataScope(resolvedScope);
        role.setStatus(resolvedStatus);
        role.setDescription(command.description());
        roleMapper.insert(role);

        replaceRolePermissions(role.getId(), targetTenantId, command.permissionIds());
        syncRoleCustomDepts(role.getId(), targetTenantId, role.getDataScope(), command.customDeptIds());
        identityDirectory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                targetTenantId, operator.userId(), operator.username(),
                "IAM_ROLE", "CREATE_ROLE", "POST", "/api/v1/system/roles", "internal", true, role.getRoleCode()));
        return toSummary(role);
    }

    @Transactional(rollbackFor = Exception.class)
    public RoleSummary updateRole(Long roleId, SaveRoleCommand command) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        IamRoleEntity role = roleMapper.selectById(roleId);
        if (role == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "角色不存在: " + roleId);
        }
        long roleTenantId = role.getTenantId() != null ? role.getTenantId() : resolveTargetTenantId(operator);
        if ("SUPER_ADMIN".equalsIgnoreCase(role.getRoleCode())
                && (!operator.isPlatformSuperAdmin() || roleTenantId != 0L)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止非平台超管或子租户修改 SUPER_ADMIN 角色");
        }
        assertCanManageExistingRole(operator, role);
        if (command.roleCode() != null && !command.roleCode().isBlank()) {
            assertRoleCodeAllowed(operator, roleTenantId, command.roleCode().trim().toUpperCase(Locale.ROOT));
        }
        if (command.dataScope() != null && !command.dataScope().isBlank()) {
            String normalizedScope = command.dataScope().trim().toUpperCase(Locale.ROOT);
            assertDataScopeAllowed(operator, normalizedScope);
            assertBoundUsersWithinOperatorScope(operator, roleTenantId, role.getId(),
                    parseDataScopeSafely(normalizedScope));
            role.setDataScope(normalizedScope);
        }
        if (command.permissionIds() != null) {
            validateRolePermissions(operator, roleTenantId, command.permissionIds());
        }
        if (command.customDeptIds() != null) {
            validateCustomDeptIds(operator, roleTenantId, role.getDataScope(), command.customDeptIds());
        }

        role.setRoleName(command.roleName().trim());
        if (command.status() != null && !command.status().isBlank()) {
            String nextStatus = validateRoleStatus(command.status(), "ACTIVE");
            if ("SUPER_ADMIN".equalsIgnoreCase(role.getRoleCode()) && !"ACTIVE".equals(nextStatus)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止停用内置超级管理员角色");
            }
            role.setStatus(nextStatus);
        }
        role.setDescription(command.description());
        roleMapper.updateById(role);

        if (command.permissionIds() != null) {
            replaceRolePermissions(roleId, roleTenantId, command.permissionIds());
        }
        if (command.customDeptIds() != null || !DataScopeLevel.CUSTOM.name().equalsIgnoreCase(role.getDataScope())) {
            syncRoleCustomDepts(roleId, roleTenantId, role.getDataScope(), command.customDeptIds());
        }
        refreshSessionsForRoleUsersAfterCommit(roleId);
        identityDirectory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                roleTenantId, operator.userId(), operator.username(),
                "IAM_ROLE", "UPDATE_ROLE", "PUT", "/api/v1/system/roles/" + roleId, "internal", true, role.getRoleCode()));
        return toSummary(role);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long roleId) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        IamRoleEntity role = roleMapper.selectById(roleId);
        if (role == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "角色不存在: " + roleId);
        }
        if ("SUPER_ADMIN".equalsIgnoreCase(role.getRoleCode())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止删除内置超级管理员角色");
        }
        assertCanManageExistingRole(operator, role);
        if (userRoleMapper != null) {
            Long boundUsers = userRoleMapper.selectCount(new LambdaQueryWrapper<IamUserRoleEntity>()
                    .eq(IamUserRoleEntity::getRoleId, roleId));
            if (boundUsers != null && boundUsers > 0) {
                throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                        "该角色仍绑定有用户，请先解绑后再删除");
            }
        }
        long roleTenantId = role.getTenantId() != null ? role.getTenantId() : resolveTargetTenantId(operator);
        rolePermissionMapper.delete(new LambdaQueryWrapper<IamRolePermissionEntity>()
                .eq(IamRolePermissionEntity::getRoleId, roleId));
        if (roleDeptMapper != null) {
            roleDeptMapper.delete(new LambdaQueryWrapper<IamRoleDeptEntity>()
                    .eq(IamRoleDeptEntity::getRoleId, roleId));
        }
        roleMapper.deleteById(roleId);
        identityDirectory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                roleTenantId, operator.userId(), operator.username(),
                "IAM_ROLE", "DELETE_ROLE", "DELETE", "/api/v1/system/roles/" + roleId, "internal", true, role.getRoleCode()));
    }

    private long resolveTargetTenantId(AuthSubject operator) {
        if (tenantLifecycleProvider != null) {
            TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
            if (seam != null) {
                Optional<Long> explicit = seam.currentExplicitTenantId();
                if (explicit != null && explicit.isPresent()) {
                    return explicit.get();
                }
            }
        }
        return operator.tenantId() == null ? 0L : operator.tenantId();
    }

    private void assertRoleCodeAllowed(AuthSubject operator, long targetTenantId, String normalizedCode) {
        if (!"SUPER_ADMIN".equalsIgnoreCase(normalizedCode)) {
            return;
        }
        if (targetTenantId != 0L) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "非平台租户禁止创建或更新 SUPER_ADMIN 角色");
        }
        if (!operator.isPlatformSuperAdmin()) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "仅平台超级管理员允许管理 SUPER_ADMIN 角色");
        }
    }

    private void assertDataScopeAllowed(AuthSubject operator, String requestedDataScope) {
        DataScopeLevel targetScope;
        try {
            targetScope = DataScopeLevel.valueOf(requestedDataScope);
        } catch (IllegalArgumentException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "非法数据权限范围: " + requestedDataScope);
        }
        if (operator.isPlatformSuperAdmin()) {
            return;
        }
        DataScopeLevel operatorScope = operator.dataScope() == null ? DataScopeLevel.SELF_ONLY : operator.dataScope();
        if (targetScope.isBroaderThan(operatorScope)
                || (operatorScope == DataScopeLevel.CUSTOM && targetScope == DataScopeLevel.DEPT_ONLY)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止创建或修改数据权限范围高于或不可比于当前操作人的角色");
        }
    }

    private String validateRoleStatus(String rawStatus, String defaultStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return defaultStatus;
        }
        String normalized = rawStatus.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法角色状态（仅支持 ACTIVE / DISABLED）: " + rawStatus);
        }
        return normalized;
    }

    /**
     * 校验角色拟绑定的菜单/按钮权限：
     * 1) 非平台租户必须严格落在该租户所属 SaaS 套餐白名单内；
     * 2) 非平台超级管理员只能授予自身已持有的权限子集，杜绝通过新建/编辑角色完成垂直提权。
     */
    private void validateRolePermissions(AuthSubject operator, long targetTenantId, List<Long> permissionIds) {
        if (permissionIds == null || permissionIds.isEmpty()) {
            return;
        }
        List<Long> distinctIds = permissionIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return;
        }
        if (targetTenantId != 0L && tenantLifecycleProvider != null) {
            TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
            if (seam != null) {
                Optional<List<Long>> packagePerms = seam.getPackagePermissionIds(targetTenantId);
                // 区分 Optional.empty()（未绑定套餐不限制）与 Optional.of([])（零权限套餐严格拦截）
                if (packagePerms != null && packagePerms.isPresent()) {
                    Set<Long> allowed = new HashSet<>(packagePerms.get());
                    for (Long permId : distinctIds) {
                        if (!allowed.contains(permId)) {
                            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                                    "权限节点超出当前租户套餐授权边界: " + permId);
                        }
                    }
                }
            }
        }
        if (operator.isPlatformSuperAdmin() || permissionMapper == null) {
            return;
        }
        Set<String> operatorPerms = operator.permissions() == null
                ? Collections.emptySet() : Set.copyOf(operator.permissions());
        List<IamPermissionEntity> perms = permissionMapper.selectList(
                new LambdaQueryWrapper<IamPermissionEntity>().in(IamPermissionEntity::getId, distinctIds));
        if (perms == null || perms.size() < distinctIds.size()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "存在无效的权限节点 ID");
        }
        for (IamPermissionEntity perm : perms) {
            if (perm.getPermCode() != null && !perm.getPermCode().isBlank()
                    && !operatorPerms.contains(perm.getPermCode())) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止授予超出当前操作人持有范围的权限: " + perm.getPermCode());
            }
        }
    }

    /**
     * 校验 CUSTOM 自定义数据权限部门 ID 归属目标租户，且非平台超管/非 ALL 操作人不得配置自身无权访问的部门。
     */
    private void validateCustomDeptIds(AuthSubject operator,
                                       long targetTenantId,
                                       String effectiveScope,
                                       List<Long> customDeptIds) {
        if (!DataScopeLevel.CUSTOM.name().equalsIgnoreCase(effectiveScope)
                || customDeptIds == null || customDeptIds.isEmpty()) {
            return;
        }
        List<Long> distinctIds = customDeptIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return;
        }
        if (departmentMapper != null) {
            Long matched = departmentMapper.selectCount(new LambdaQueryWrapper<IamDepartmentEntity>()
                    .in(IamDepartmentEntity::getId, distinctIds)
                    .eq(IamDepartmentEntity::getTenantId, targetTenantId));
            if (matched == null || matched < distinctIds.size()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "存在无效或不属于当前租户的自定义数据权限部门 ID");
            }
        }
        if (!operator.isPlatformSuperAdmin() && operator.dataScope() != DataScopeLevel.ALL) {
            Set<Long> accessible = operator.accessibleDeptIds() == null
                    ? Collections.emptySet() : operator.accessibleDeptIds();
            if (!accessible.containsAll(distinctIds)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止为角色配置超出当前操作人可访问范围的自定义部门");
            }
        }
    }

    /**
     * 越级角色管控防线：禁止非平台超管编辑、停用或删除权限/数据范围高于自身的既有角色（如 TENANT_ADMIN）。
     */
    private void assertCanManageExistingRole(AuthSubject operator, IamRoleEntity role) {
        if (operator.isPlatformSuperAdmin() || role == null) {
            return;
        }
        DataScopeLevel operatorScope = operator.dataScope() == null ? DataScopeLevel.SELF_ONLY : operator.dataScope();
        DataScopeLevel existingScope = parseDataScopeSafely(role.getDataScope());
        if (existingScope.isBroaderThan(operatorScope)
                || (operatorScope == DataScopeLevel.CUSTOM && existingScope == DataScopeLevel.DEPT_ONLY)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止操作数据权限范围高于或不可比于当前操作人的角色: " + role.getRoleCode());
        }
        if (existingScope == DataScopeLevel.CUSTOM && operatorScope != DataScopeLevel.ALL && roleDeptMapper != null) {
            List<Long> existingDepts = roleDeptMapper.selectList(
                            new LambdaQueryWrapper<IamRoleDeptEntity>()
                                    .eq(IamRoleDeptEntity::getRoleId, role.getId()))
                    .stream()
                    .map(IamRoleDeptEntity::getDepartmentId)
                    .filter(Objects::nonNull)
                    .toList();
            Set<Long> accessible = operator.accessibleDeptIds() == null
                    ? Collections.emptySet() : operator.accessibleDeptIds();
            if (!accessible.containsAll(existingDepts)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止操作包含超出当前操作人可访问部门的角色: " + role.getRoleCode());
            }
        }
        long roleTenantId = role.getTenantId() == null ? 0L : role.getTenantId();
        assertBoundUsersWithinOperatorScope(operator, roleTenantId, role.getId(), existingScope);
        if (permissionMapper != null && role.getId() != null) {
            List<Long> boundPermIds = rolePermissionMapper.selectList(
                            new LambdaQueryWrapper<IamRolePermissionEntity>()
                                    .eq(IamRolePermissionEntity::getRoleId, role.getId()))
                    .stream()
                    .map(IamRolePermissionEntity::getPermissionId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (!boundPermIds.isEmpty()) {
                Set<String> operatorPerms = operator.permissions() == null
                        ? Collections.emptySet() : Set.copyOf(operator.permissions());
                List<IamPermissionEntity> perms = permissionMapper.selectList(
                        new LambdaQueryWrapper<IamPermissionEntity>()
                                .in(IamPermissionEntity::getId, boundPermIds)
                                .eq(IamPermissionEntity::getStatus, "ACTIVE"));
                if (perms != null) {
                    for (IamPermissionEntity perm : perms) {
                        if (perm.getPermCode() != null && !perm.getPermCode().isBlank()
                                && !operatorPerms.contains(perm.getPermCode())) {
                            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                                    "禁止操作持有超出当前操作人权限范围的角色: " + role.getRoleCode());
                        }
                    }
                }
            }
        }
    }

    /**
     * 防止非 ALL 操作人通过编辑已绑定给域外/上级部门用户的角色，将其数据权限扩张至自身无权访问的部门或子树。
     */
    private void assertBoundUsersWithinOperatorScope(AuthSubject operator,
                                                     long roleTenantId,
                                                     Long roleId,
                                                     DataScopeLevel targetScope) {
        if (operator.isPlatformSuperAdmin() || roleId == null || userRoleMapper == null || userMapper == null) {
            return;
        }
        DataScopeLevel operatorScope = operator.dataScope() == null ? DataScopeLevel.SELF_ONLY : operator.dataScope();
        if (operatorScope == DataScopeLevel.ALL) {
            return;
        }
        if (targetScope != DataScopeLevel.DEPT_ONLY && targetScope != DataScopeLevel.DEPT_AND_CHILDREN) {
            return;
        }
        List<Long> boundUserIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<IamUserRoleEntity>().eq(IamUserRoleEntity::getRoleId, roleId))
                .stream()
                .map(IamUserRoleEntity::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (boundUserIds.isEmpty()) {
            return;
        }
        List<IamUserEntity> boundUsers = userMapper.selectList(
                new LambdaQueryWrapper<IamUserEntity>().in(IamUserEntity::getId, boundUserIds));
        if (boundUsers == null || boundUsers.isEmpty()) {
            return;
        }
        Set<Long> operatorAccessibleDepts = operator.accessibleDeptIds() == null
                ? Collections.emptySet() : operator.accessibleDeptIds();
        for (IamUserEntity user : boundUsers) {
            Long userDeptId = user.getDepartmentId();
            if (userDeptId == null) {
                continue;
            }
            if (targetScope == DataScopeLevel.DEPT_ONLY) {
                if (!operatorAccessibleDepts.contains(userDeptId)) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止修改或扩张已绑定域外部门用户的 DEPT_ONLY 角色数据范围");
                }
            } else {
                Set<Long> expanded = expandDepartmentSubtree(userDeptId, roleTenantId);
                if (!operatorAccessibleDepts.containsAll(expanded)) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止修改或扩张已绑定用户展开子树超出当前操作人范围的 DEPT_AND_CHILDREN 角色");
                }
            }
        }
    }

    private Set<Long> expandDepartmentSubtree(Long deptId, long targetTenantId) {
        Set<Long> expanded = new HashSet<>();
        expanded.add(deptId);
        if (identityDirectory != null) {
            Set<Long> fromDir = identityDirectory.resolveAccessibleDepartmentIds(
                    deptId, DataScopeLevel.DEPT_AND_CHILDREN);
            if (fromDir != null) {
                expanded.addAll(fromDir);
            }
        }
        if (departmentMapper != null) {
            List<IamDepartmentEntity> tenantDepts = departmentMapper.selectList(
                    new LambdaQueryWrapper<IamDepartmentEntity>()
                            .eq(IamDepartmentEntity::getTenantId, targetTenantId));
            if (tenantDepts != null) {
                String idStr = String.valueOf(deptId);
                String token = "," + idStr + ",";
                for (IamDepartmentEntity d : tenantDepts) {
                    if (d.getId() == null) {
                        continue;
                    }
                    String anc = d.getAncestors();
                    if (anc != null && (anc.equals(idStr)
                            || anc.endsWith("," + idStr)
                            || anc.contains(token))) {
                        expanded.add(d.getId());
                    }
                }
            }
        }
        return expanded;
    }

    private DataScopeLevel parseDataScopeSafely(String raw) {
        if (raw == null || raw.isBlank()) {
            return DataScopeLevel.SELF_ONLY;
        }
        try {
            return DataScopeLevel.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return DataScopeLevel.SELF_ONLY;
        }
    }

    private void refreshSessionsForRoleUsersAfterCommit(Long roleId) {
        if (userRoleMapper == null || roleId == null) {
            return;
        }
        List<Long> affectedUserIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<IamUserRoleEntity>().eq(IamUserRoleEntity::getRoleId, roleId))
                .stream()
                .map(IamUserRoleEntity::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (affectedUserIds.isEmpty()) {
            return;
        }
        AfterCommitExecutor.runAfterCommit(() -> {
            for (Long uid : affectedUserIds) {
                refreshActiveSessionSafely(uid);
            }
        });
    }

    private void refreshActiveSessionSafely(Long userId) {
        try {
            SaSession session = StpUtil.getSessionByLoginId(userId, false);
            if (session == null) {
                return;
            }
            Object existing = session.get(AuthContextHelper.SESSION_SUBJECT_KEY);
            String deviceType = existing instanceof AuthSubject sub ? sub.deviceType() : "WEB";
            identityDirectory.loadSubjectByUserId(userId, deviceType).ifPresentOrElse(
                    fresh -> session.set(AuthContextHelper.SESSION_SUBJECT_KEY, fresh),
                    () -> StpUtil.kickout(userId));
        } catch (Exception ignored) {
            // 非 Web 单元测试环境下无 Sa-Token 容器时安全跳过
        }
    }

    private void replaceRolePermissions(Long roleId, Long tenantId, List<Long> permissionIds) {
        rolePermissionMapper.delete(new LambdaQueryWrapper<IamRolePermissionEntity>()
                .eq(IamRolePermissionEntity::getRoleId, roleId));
        if (permissionIds == null || permissionIds.isEmpty()) {
            return;
        }
        for (Long permId : permissionIds.stream().distinct().toList()) {
            IamRolePermissionEntity rel = new IamRolePermissionEntity();
            rel.setTenantId(tenantId == null ? 0L : tenantId);
            rel.setRoleId(roleId);
            rel.setPermissionId(permId);
            rolePermissionMapper.insert(rel);
        }
    }

    private void syncRoleCustomDepts(Long roleId, Long tenantId, String dataScope, List<Long> customDeptIds) {
        if (roleDeptMapper == null) {
            return;
        }
        roleDeptMapper.delete(new LambdaQueryWrapper<IamRoleDeptEntity>().eq(IamRoleDeptEntity::getRoleId, roleId));
        if (!DataScopeLevel.CUSTOM.name().equalsIgnoreCase(dataScope)
                || customDeptIds == null || customDeptIds.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (Long deptId : customDeptIds.stream().filter(Objects::nonNull).distinct().toList()) {
            IamRoleDeptEntity rel = new IamRoleDeptEntity();
            rel.setTenantId(tenantId == null ? 0L : tenantId);
            rel.setRoleId(roleId);
            rel.setDepartmentId(deptId);
            rel.setCreatedAt(now);
            roleDeptMapper.insert(rel);
        }
    }

    private Map<Long, List<Long>> batchLoadPermissionIds(List<Long> roleIds) {
        if (roleIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<Long>> map = new HashMap<>();
        List<IamRolePermissionEntity> list = rolePermissionMapper.selectList(
                new LambdaQueryWrapper<IamRolePermissionEntity>().in(IamRolePermissionEntity::getRoleId, roleIds));
        for (IamRolePermissionEntity rel : list) {
            map.computeIfAbsent(rel.getRoleId(), k -> new ArrayList<>()).add(rel.getPermissionId());
        }
        return map;
    }

    private Map<Long, List<Long>> batchLoadCustomDeptIds(List<Long> roleIds) {
        if (roleDeptMapper == null || roleIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<Long>> map = new HashMap<>();
        List<IamRoleDeptEntity> list = roleDeptMapper.selectList(
                new LambdaQueryWrapper<IamRoleDeptEntity>().in(IamRoleDeptEntity::getRoleId, roleIds));
        for (IamRoleDeptEntity rel : list) {
            map.computeIfAbsent(rel.getRoleId(), k -> new ArrayList<>()).add(rel.getDepartmentId());
        }
        return map;
    }

    private RoleSummary toSummary(IamRoleEntity entity) {
        List<Long> permIds = rolePermissionMapper.selectList(
                        new LambdaQueryWrapper<IamRolePermissionEntity>()
                                .eq(IamRolePermissionEntity::getRoleId, entity.getId()))
                .stream()
                .map(IamRolePermissionEntity::getPermissionId)
                .toList();
        List<Long> customDeptIds = roleDeptMapper == null
                ? Collections.emptyList()
                : roleDeptMapper.selectList(
                                new LambdaQueryWrapper<IamRoleDeptEntity>()
                                        .eq(IamRoleDeptEntity::getRoleId, entity.getId()))
                        .stream()
                        .map(IamRoleDeptEntity::getDepartmentId)
                        .toList();
        return new RoleSummary(
                entity.getId(),
                entity.getRoleCode(),
                entity.getRoleName(),
                entity.getDataScope(),
                entity.getStatus(),
                entity.getDescription(),
                permIds,
                customDeptIds
        );
    }

    public record RoleSummary(
            Long id,
            String roleCode,
            String roleName,
            String dataScope,
            String status,
            String description,
            List<Long> permissionIds,
            List<Long> customDeptIds
    ) {
        /** 向后兼容的 7 参数构造器。 */
        public RoleSummary(Long id, String roleCode, String roleName, String dataScope,
                           String status, String description, List<Long> permissionIds) {
            this(id, roleCode, roleName, dataScope, status, description, permissionIds, Collections.emptyList());
        }
    }

    public record SaveRoleCommand(
            String roleCode,
            String roleName,
            String dataScope,
            String status,
            String description,
            List<Long> permissionIds,
            List<Long> customDeptIds
    ) {
        /** 向后兼容的 6 参数构造器。 */
        public SaveRoleCommand(String roleCode, String roleName, String dataScope,
                               String status, String description, List<Long> permissionIds) {
            this(roleCode, roleName, dataScope, status, description, permissionIds, null);
        }
    }
}
