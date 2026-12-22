package com.bootfather.core.system.service;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import cn.idev.excel.FastExcel;
import cn.idev.excel.context.AnalysisContext;
import cn.idev.excel.read.listener.ReadListener;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.PasswordPolicyValidator;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.excel.ExcelCellSecurity;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.persistence.AfterCommitExecutor;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.framework.sensitive.Sensitive;
import com.bootfather.core.framework.sensitive.SensitiveStrategy;
import com.bootfather.core.system.domain.IamDepartmentEntity;
import com.bootfather.core.system.domain.IamPermissionEntity;
import com.bootfather.core.system.domain.IamPositionEntity;
import com.bootfather.core.system.domain.IamRoleDeptEntity;
import com.bootfather.core.system.domain.IamRoleEntity;
import com.bootfather.core.system.domain.IamRolePermissionEntity;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.domain.IamUserPositionEntity;
import com.bootfather.core.system.domain.IamUserRoleEntity;
import com.bootfather.core.system.mapper.IamDepartmentMapper;
import com.bootfather.core.system.mapper.IamPermissionMapper;
import com.bootfather.core.system.mapper.IamPositionMapper;
import com.bootfather.core.system.mapper.IamRoleDeptMapper;
import com.bootfather.core.system.mapper.IamRoleMapper;
import com.bootfather.core.system.mapper.IamRolePermissionMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import com.bootfather.core.system.mapper.IamUserPositionMapper;
import com.bootfather.core.system.mapper.IamUserRoleMapper;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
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
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 用户全生命周期管理服务（集成行级数据权限防越权、租户席位配额、岗位关联、批量防 N+1 加载、强口令校验与 SM4 手机号加密）。
 */
@Service
public class IamUserService {

    private static final int MAX_EXPORT_ROWS = 10_000;
    private static final int MAX_IMPORT_ROWS = 5_000;

    private final IamUserMapper userMapper;
    private final IamUserRoleMapper userRoleMapper;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final SecurityBaselineProperties securityProperties;
    private final IdentityDirectorySeam identityDirectory;
    private final IamUserPositionMapper userPositionMapper;
    private final IamDepartmentMapper departmentMapper;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;
    private final IamRoleMapper roleMapper;
    private final IamRolePermissionMapper rolePermissionMapper;
    private final IamPermissionMapper permissionMapper;
    private final IamRoleDeptMapper roleDeptMapper;
    private final IamPositionMapper positionMapper;

    public IamUserService(IamUserMapper userMapper,
                          IamUserRoleMapper userRoleMapper,
                          PasswordPolicyValidator passwordPolicyValidator,
                          SecurityBaselineProperties securityProperties,
                          IdentityDirectorySeam identityDirectory) {
        this(userMapper, userRoleMapper, passwordPolicyValidator, securityProperties,
                identityDirectory, null, null, null, null, null, null, null, null);
    }

    public IamUserService(IamUserMapper userMapper,
                          IamUserRoleMapper userRoleMapper,
                          PasswordPolicyValidator passwordPolicyValidator,
                          SecurityBaselineProperties securityProperties,
                          IdentityDirectorySeam identityDirectory,
                          IamUserPositionMapper userPositionMapper,
                          IamDepartmentMapper departmentMapper,
                          ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this(userMapper, userRoleMapper, passwordPolicyValidator, securityProperties,
                identityDirectory, userPositionMapper, departmentMapper, tenantLifecycleProvider,
                null, null, null, null, null);
    }

    public IamUserService(IamUserMapper userMapper,
                          IamUserRoleMapper userRoleMapper,
                          PasswordPolicyValidator passwordPolicyValidator,
                          SecurityBaselineProperties securityProperties,
                          IdentityDirectorySeam identityDirectory,
                          IamUserPositionMapper userPositionMapper,
                          IamDepartmentMapper departmentMapper,
                          ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                          IamRoleMapper roleMapper,
                          IamRolePermissionMapper rolePermissionMapper,
                          IamPermissionMapper permissionMapper,
                          IamRoleDeptMapper roleDeptMapper) {
        this(userMapper, userRoleMapper, passwordPolicyValidator, securityProperties,
                identityDirectory, userPositionMapper, departmentMapper, tenantLifecycleProvider,
                roleMapper, rolePermissionMapper, permissionMapper, roleDeptMapper, null);
    }

    @Autowired
    public IamUserService(IamUserMapper userMapper,
                          IamUserRoleMapper userRoleMapper,
                          PasswordPolicyValidator passwordPolicyValidator,
                          SecurityBaselineProperties securityProperties,
                          IdentityDirectorySeam identityDirectory,
                          IamUserPositionMapper userPositionMapper,
                          IamDepartmentMapper departmentMapper,
                          ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider,
                          IamRoleMapper roleMapper,
                          IamRolePermissionMapper rolePermissionMapper,
                          IamPermissionMapper permissionMapper,
                          IamRoleDeptMapper roleDeptMapper,
                          ObjectProvider<IamPositionMapper> positionMapperProvider) {
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.passwordPolicyValidator = passwordPolicyValidator;
        this.securityProperties = securityProperties;
        this.identityDirectory = identityDirectory;
        this.userPositionMapper = userPositionMapper;
        this.departmentMapper = departmentMapper;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
        this.roleMapper = roleMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.permissionMapper = permissionMapper;
        this.roleDeptMapper = roleDeptMapper;
        this.positionMapper = positionMapperProvider != null ? positionMapperProvider.getIfAvailable() : null;
    }

    /**
     * 按行级数据权限分页查询用户列表。
     *
     * @param query        分页与关键字条件
     * @param departmentId 可选部门筛选
     * @return 受数据权限约束的用户分页视图
     */
    public PageResult<UserSummary> pageUsers(PageQuery query, Long departmentId) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        LambdaQueryWrapper<IamUserEntity> wrapper = new LambdaQueryWrapper<>();
        applyRowDataScope(wrapper, subject);

        if (departmentId != null) {
            wrapper.eq(IamUserEntity::getDepartmentId, departmentId);
        }
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(IamUserEntity::getUsername, kw)
                    .or().like(IamUserEntity::getDisplayName, kw)
                    .or().like(IamUserEntity::getEmail, kw));
        }
        wrapper.orderByDesc(IamUserEntity::getCreatedAt);

        Page<IamUserEntity> page = userMapper.selectPage(new Page<>(query.getPage(), query.getPageSize()), wrapper);
        List<IamUserEntity> records = page.getRecords();
        if (records == null || records.isEmpty()) {
            return PageResult.of(Collections.emptyList(), page.getTotal(), page.getCurrent(), page.getSize());
        }
        // 批量加载部门名称、角色关联与岗位关联，彻底消除分页列表 N+1 查询
        List<Long> userIds = records.stream().map(IamUserEntity::getId).filter(Objects::nonNull).toList();
        Set<Long> deptIds = records.stream().map(IamUserEntity::getDepartmentId).filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<Long, List<Long>> roleIdsByUser = batchLoadRoleIds(userIds);
        Map<Long, List<Long>> positionIdsByUser = batchLoadPositionIds(userIds);
        Map<Long, String> deptNameById = batchLoadDepartmentNames(deptIds);

        List<UserSummary> items = records.stream()
                .map(e -> toSummary(
                        e,
                        deptNameById.getOrDefault(e.getDepartmentId(), ""),
                        roleIdsByUser.getOrDefault(e.getId(), Collections.emptyList()),
                        positionIdsByUser.getOrDefault(e.getId(), Collections.emptyList())))
                .toList();
        return PageResult.of(items, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 创建新用户并绑定角色与岗位（自动执行租户席位配额校验、数据范围防护、强口令校验与国密加盐加密）。
     *
     * @param command 创建命令
     * @return 创建后的用户视图
     */
    @Transactional(rollbackFor = Exception.class)
    public UserSummary createUser(CreateUserCommand command) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        Long targetTenantId = resolveTargetTenantId(operator);
        assertTargetDepartmentAllowed(operator, targetTenantId, command.departmentId());
        assertTenantUserQuota(targetTenantId, 1);
        passwordPolicyValidator.validateOrThrow(command.password());
        validateAssignableRoles(operator, targetTenantId, command.roleIds(), null, command.departmentId());
        validatePositionIds(targetTenantId, command.positionIds());
        String resolvedStatus = validateUserStatus(command.status(), "ACTIVE");

        String normalizedUsername = command.username() == null ? "" : command.username().trim();
        validateUsernameFormat(normalizedUsername);
        Long existing = userMapper.selectCount(new LambdaQueryWrapper<IamUserEntity>()
                .eq(IamUserEntity::getUsername, normalizedUsername)
                .eq(IamUserEntity::getTenantId, targetTenantId));
        if (existing != null && existing > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "账号已存在: " + normalizedUsername);
        }

        IamUserEntity entity = new IamUserEntity();
        entity.setTenantId(targetTenantId);
        entity.setUsername(normalizedUsername);
        entity.setPasswordHash(SmCryptoToolkit.hashPassword(command.password()));
        entity.setDisplayName(command.displayName().trim());
        entity.setEmail(command.email());
        if (command.phone() != null && !command.phone().isBlank()) {
            entity.setPhoneEncrypted(SmCryptoToolkit.sm4EncryptCbc(
                    command.phone().trim(), securityProperties.getFieldSm4Key()));
        }
        entity.setDepartmentId(command.departmentId());
        entity.setStatus(resolvedStatus);
        userMapper.insert(entity);

        replaceUserRoles(entity.getId(), targetTenantId, command.roleIds());
        replaceUserPositions(entity.getId(), targetTenantId, command.positionIds());
        recordAudit(operator, targetTenantId, "CREATE_USER", "POST", "/api/v1/system/users",
                "创建用户 " + entity.getUsername());
        return toSummary(entity);
    }

    /**
     * 更新用户基础信息、角色与岗位关联（强制执行行级数据权限防越权 IDOR 与垂直提权校验）。
     *
     * @param userId  目标用户主键
     * @param command 更新载荷
     * @return 更新后的用户视图
     */
    @Transactional(rollbackFor = Exception.class)
    public UserSummary updateUser(Long userId, UpdateUserCommand command) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        IamUserEntity entity = userMapper.selectById(userId);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "用户不存在: " + userId);
        }
        assertWithinDataScope(operator, entity);
        assertCanManageTargetUser(operator, entity);
        Long targetTenantId = entity.getTenantId() != null ? entity.getTenantId() : resolveTargetTenantId(operator);
        Long effectiveDeptId = command.departmentId() != null ? command.departmentId() : entity.getDepartmentId();
        if (command.departmentId() != null) {
            assertTargetDepartmentAllowed(operator, targetTenantId, command.departmentId());
        }
        if (command.roleIds() != null) {
            validateAssignableRoles(operator, targetTenantId, command.roleIds(), entity.getId(), effectiveDeptId);
            assertBuiltinAdminKeepsSuperAdminRole(entity, command.roleIds());
        } else if (command.departmentId() != null && !Objects.equals(command.departmentId(), entity.getDepartmentId())) {
            // 仅调岗未改角色（含编辑自身）时，校验目标账号既有 DEPT_AND_CHILDREN / DEPT_ONLY 角色在新部门下展开后不越权扩张
            assertExistingRolesAllowedForDepartment(operator, targetTenantId, entity.getId(), effectiveDeptId);
        }
        if (command.positionIds() != null) {
            validatePositionIds(targetTenantId, command.positionIds());
        }

        Long previousDeptId = entity.getDepartmentId();
        entity.setDisplayName(command.displayName().trim());
        if (command.email() != null && !command.email().contains("*")) {
            entity.setEmail(command.email().trim());
        }
        if (command.phone() != null && !command.phone().isBlank() && !command.phone().contains("*")) {
            entity.setPhoneEncrypted(SmCryptoToolkit.sm4EncryptCbc(
                    command.phone().trim(), securityProperties.getFieldSm4Key()));
        }
        if (command.departmentId() != null) {
            entity.setDepartmentId(command.departmentId());
        }
        if (command.status() != null && !command.status().isBlank()) {
            String nextStatus = validateUserStatus(command.status(), "ACTIVE");
            boolean isPlatformBuiltinAdmin = "admin".equalsIgnoreCase(entity.getUsername())
                    && Objects.equals(0L, entity.getTenantId() == null ? 0L : entity.getTenantId());
            if (!"ACTIVE".equals(nextStatus)
                    && (isPlatformBuiltinAdmin
                    || Objects.equals(operator.userId(), entity.getId()))) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止停用内置超级管理员账号或当前登录账号自身");
            }
            entity.setStatus(nextStatus);
        }
        userMapper.updateById(entity);
        if (command.roleIds() != null) {
            replaceUserRoles(entity.getId(), targetTenantId, command.roleIds());
        }
        if (command.positionIds() != null) {
            replaceUserPositions(entity.getId(), targetTenantId, command.positionIds());
        }
        Long updatedUserId = entity.getId();
        if ("DISABLED".equalsIgnoreCase(entity.getStatus())) {
            AfterCommitExecutor.runAfterCommit(() -> kickoutSafely(updatedUserId));
        } else if (command.roleIds() != null || !Objects.equals(previousDeptId, entity.getDepartmentId())) {
            AfterCommitExecutor.runAfterCommit(() -> refreshActiveSessionSafely(updatedUserId));
        }
        recordAudit(operator, targetTenantId, "UPDATE_USER", "PUT", "/api/v1/system/users/" + userId,
                "更新用户 " + entity.getUsername());
        return toSummary(entity);
    }

    /**
     * 逻辑删除用户（禁止删除内置超级管理员、当前操作人自身及数据权限范围外账号，并立即踢出在线会话）。
     *
     * @param userId 目标用户主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteUser(Long userId) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        if (operator.userId().equals(userId)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "禁止删除当前正在登录的账号");
        }
        IamUserEntity entity = userMapper.selectById(userId);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "用户不存在: " + userId);
        }
        assertWithinDataScope(operator, entity);
        assertCanManageTargetUser(operator, entity);
        if ("admin".equalsIgnoreCase(entity.getUsername())
                && Objects.equals(0L, entity.getTenantId() == null ? 0L : entity.getTenantId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "禁止删除内置超级管理员账号");
        }
        // 同步清理硬删除关联表（bf_iam_user_role / bf_iam_user_position），防止逻辑删除用户后留下孤儿绑定永久锁死角色与岗位删除
        if (userRoleMapper != null) {
            userRoleMapper.delete(new LambdaQueryWrapper<IamUserRoleEntity>()
                    .eq(IamUserRoleEntity::getUserId, userId));
        }
        if (userPositionMapper != null) {
            userPositionMapper.delete(new LambdaQueryWrapper<IamUserPositionEntity>()
                    .eq(IamUserPositionEntity::getUserId, userId));
        }
        userMapper.deleteById(userId);
        AfterCommitExecutor.runAfterCommit(() -> kickoutSafely(userId));
        Long targetTenantId = entity.getTenantId() != null ? entity.getTenantId() : resolveTargetTenantId(operator);
        recordAudit(operator, targetTenantId, "DELETE_USER", "DELETE", "/api/v1/system/users/" + userId,
                "删除用户 " + entity.getUsername());
    }

    /**
     * 管理员重置目标用户登录口令（执行数据范围防越权校验、等保强口令校验并强制下线旧会话）。
     *
     * @param userId      目标用户主键
     * @param newPassword 新登录口令
     */
    @Transactional(rollbackFor = Exception.class)
    public void resetUserPassword(Long userId, String newPassword) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        passwordPolicyValidator.validateOrThrow(newPassword);
        IamUserEntity entity = userMapper.selectById(userId);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "用户不存在: " + userId);
        }
        assertWithinDataScope(operator, entity);
        assertCanManageTargetUser(operator, entity);
        entity.setPasswordHash(SmCryptoToolkit.hashPassword(newPassword));
        userMapper.updateById(entity);
        if (!operator.userId().equals(userId)) {
            AfterCommitExecutor.runAfterCommit(() -> kickoutSafely(userId));
        }
        Long targetTenantId = entity.getTenantId() != null ? entity.getTenantId() : resolveTargetTenantId(operator);
        recordAudit(operator, targetTenantId, "RESET_PASSWORD", "PUT",
                "/api/v1/system/users/" + userId + "/reset-password",
                "重置用户口令 " + entity.getUsername());
    }

    /**
     * 按当前角色行级数据范围导出用户列表至 FastExcel ({@code .xlsx})，手机号自动脱敏且绝不导出口令字段。
     *
     * @param departmentId 可选部门过滤
     * @return XLSX 字节数组
     */
    public byte[] exportUsersToExcel(Long departmentId) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        LambdaQueryWrapper<IamUserEntity> wrapper = new LambdaQueryWrapper<>();
        applyRowDataScope(wrapper, subject);
        if (departmentId != null) {
            wrapper.eq(IamUserEntity::getDepartmentId, departmentId);
        }
        wrapper.orderByAsc(IamUserEntity::getId);

        boolean canViewPlainEmail = subject != null && subject.isPlatformSuperAdmin();
        Page<IamUserEntity> requestPage = new Page<>(1, MAX_EXPORT_ROWS, false);
        // 显式放宽单次导出的 maxLimit，避免被 PaginationInnerInterceptor 全局默认 500 行上限静默截断
        requestPage.setMaxLimit((long) MAX_EXPORT_ROWS);
        Page<IamUserEntity> exportPage = userMapper.selectPage(requestPage, wrapper);
        List<IamUserEntity> exportRecords = (exportPage != null && exportPage.getRecords() != null)
                ? exportPage.getRecords() : List.of();
        List<IamUserExcelRow> rows = exportRecords.stream()
                .map(e -> new IamUserExcelRow(
                        ExcelCellSecurity.neutralizeFormula(e.getUsername()),
                        ExcelCellSecurity.neutralizeFormula(e.getDisplayName()),
                        ExcelCellSecurity.neutralizeFormula(canViewPlainEmail
                                ? e.getEmail()
                                : SensitiveStrategy.EMAIL.mask(e.getEmail())),
                        ExcelCellSecurity.neutralizeFormula(maskDecryptedPhone(e.getPhoneEncrypted())),
                        e.getDepartmentId(),
                        ExcelCellSecurity.neutralizeFormula(e.getStatus())))
                .toList();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FastExcel.write(out, IamUserExcelRow.class)
                .sheet("系统用户")
                .doWrite(rows);
        return out.toByteArray();
    }

    /**
     * 通过 FastExcel 批量导入并 Upsert 用户记录（自动忽略内置 {@code admin} 账号防误覆盖）。
     *
     * @param inputStream     XLSX 文件输入流
     * @param defaultPassword 新建用户的初始强口令（为空时使用等保合规模板初始密码）
     * @return 导入统计结果
     */
    @Transactional(rollbackFor = Exception.class)
    public UserImportResult importUsersFromExcel(InputStream inputStream, String defaultPassword) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        String resolvedPassword = (defaultPassword == null || defaultPassword.isBlank())
                ? "BootFather@2026!" : defaultPassword.trim();
        passwordPolicyValidator.validateOrThrow(resolvedPassword);

        List<IamUserExcelRow> parsedRows = new ArrayList<>();
        try {
            FastExcel.read(inputStream, IamUserExcelRow.class, new ReadListener<IamUserExcelRow>() {
                @Override
                public void invoke(IamUserExcelRow data, AnalysisContext context) {
                    if (data != null && data.getUsername() != null && !data.getUsername().isBlank()) {
                        if (parsedRows.size() >= MAX_IMPORT_ROWS) {
                            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                                    "单次导入用户不能超过 " + MAX_IMPORT_ROWS + " 条");
                        }
                        parsedRows.add(data);
                    }
                }

                @Override
                public void doAfterAllAnalysed(AnalysisContext context) {
                    // 解析完毕后在事务中统一校验并幂等落库
                }
            }).sheet().doRead();
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            if (ex.getCause() instanceof BootFatherException bfe) {
                throw bfe;
            }
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "解析用户 Excel 失败: " + ex.getMessage(), ex);
        }

        int created = 0;
        int updated = 0;
        int skipped = 0;
        Long targetTenantId = resolveTargetTenantId(operator);
        for (IamUserExcelRow row : parsedRows) {
            String username = row.getUsername().trim();
            if ("admin".equalsIgnoreCase(username)
                    && Objects.equals(0L, targetTenantId == null ? 0L : targetTenantId)) {
                skipped++;
                continue;
            }
            validateUsernameFormat(username);
            String displayName = (row.getDisplayName() == null || row.getDisplayName().isBlank())
                    ? username : row.getDisplayName().trim();
            String status = (row.getStatus() == null || row.getStatus().isBlank())
                    ? "ACTIVE" : row.getStatus().trim().toUpperCase(Locale.ROOT);
            if (!"ACTIVE".equals(status) && !"DISABLED".equals(status)) {
                status = "ACTIVE";
            }

            IamUserEntity existing = userMapper.selectOne(new LambdaQueryWrapper<IamUserEntity>()
                    .eq(IamUserEntity::getUsername, username)
                    .eq(IamUserEntity::getTenantId, targetTenantId)
                    .last("LIMIT 1"));
            if (existing != null) {
                assertWithinDataScope(operator, existing);
                assertCanManageTargetUser(operator, existing);
                if ("DISABLED".equalsIgnoreCase(status) && Objects.equals(operator.userId(), existing.getId())) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止在批量导入中停用当前登录账号自身");
                }
                Long previousDeptId = existing.getDepartmentId();
                existing.setDisplayName(displayName);
                if (row.getEmail() != null && !row.getEmail().isBlank() && !row.getEmail().contains("*")) {
                    existing.setEmail(row.getEmail().trim());
                }
                if (row.getPhone() != null && !row.getPhone().isBlank() && !row.getPhone().contains("*")) {
                    existing.setPhoneEncrypted(SmCryptoToolkit.sm4EncryptCbc(
                            row.getPhone().trim(), securityProperties.getFieldSm4Key()));
                }
                if (row.getDepartmentId() != null) {
                    assertTargetDepartmentAllowed(operator, targetTenantId, row.getDepartmentId());
                    if (!Objects.equals(row.getDepartmentId(), existing.getDepartmentId())) {
                        assertExistingRolesAllowedForDepartment(operator, targetTenantId,
                                existing.getId(), row.getDepartmentId());
                    }
                    existing.setDepartmentId(row.getDepartmentId());
                }
                existing.setStatus(status);
                userMapper.updateById(existing);
                Long updatedUserId = existing.getId();
                if ("DISABLED".equalsIgnoreCase(status)) {
                    AfterCommitExecutor.runAfterCommit(() -> kickoutSafely(updatedUserId));
                } else if (!Objects.equals(previousDeptId, existing.getDepartmentId())) {
                    AfterCommitExecutor.runAfterCommit(() -> refreshActiveSessionSafely(updatedUserId));
                }
                updated++;
            } else {
                assertTargetDepartmentAllowed(operator, targetTenantId, row.getDepartmentId());
                assertTenantUserQuota(targetTenantId, 1);
                IamUserEntity fresh = new IamUserEntity();
                fresh.setTenantId(targetTenantId);
                fresh.setUsername(username);
                fresh.setPasswordHash(SmCryptoToolkit.hashPassword(resolvedPassword));
                fresh.setDisplayName(displayName);
                String importEmail = (row.getEmail() != null && !row.getEmail().isBlank() && !row.getEmail().contains("*"))
                        ? row.getEmail().trim() : "";
                fresh.setEmail(importEmail);
                if (row.getPhone() != null && !row.getPhone().isBlank() && !row.getPhone().contains("*")) {
                    fresh.setPhoneEncrypted(SmCryptoToolkit.sm4EncryptCbc(
                            row.getPhone().trim(), securityProperties.getFieldSm4Key()));
                }
                fresh.setDepartmentId(row.getDepartmentId());
                fresh.setStatus(status);
                userMapper.insert(fresh);
                created++;
            }
        }
        return new UserImportResult(created, updated, skipped, parsedRows.size());
    }

    private void applyRowDataScope(LambdaQueryWrapper<IamUserEntity> wrapper, AuthSubject subject) {
        DataScopeLevel scope = subject.dataScope();
        if (scope == DataScopeLevel.ALL) {
            return;
        }
        if (scope == DataScopeLevel.SELF_ONLY) {
            wrapper.eq(IamUserEntity::getId, subject.userId());
            return;
        }
        Set<Long> allowedDepts = subject.accessibleDeptIds();
        if (allowedDepts == null || allowedDepts.isEmpty()) {
            wrapper.eq(IamUserEntity::getId, subject.userId());
        } else if (scope == DataScopeLevel.CUSTOM) {
            wrapper.and(w -> w.in(IamUserEntity::getDepartmentId, allowedDepts)
                    .or().eq(IamUserEntity::getId, subject.userId()));
        } else {
            wrapper.in(IamUserEntity::getDepartmentId, allowedDepts);
        }
    }

    private void assertTenantUserQuota(Long tenantId, int additionalUsers) {
        if (tenantLifecycleProvider == null) {
            return;
        }
        TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
        if (seam == null) {
            return;
        }
        Long safeTenant = tenantId == null ? 0L : tenantId;
        var quotaOpt = seam.getMaxUsersQuota(safeTenant);
        if (quotaOpt.isEmpty()) {
            return;
        }
        int maxUsers = quotaOpt.get();
        Long currentCount = userMapper.selectCount(new LambdaQueryWrapper<IamUserEntity>()
                .eq(IamUserEntity::getTenantId, safeTenant));
        long current = currentCount == null ? 0L : currentCount;
        if (current + additionalUsers > maxUsers) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT,
                    "当前租户用户数已达配额上限（" + maxUsers + " 席位），请升级租户套餐或释放账号后再创建");
        }
    }

    private void assertWithinDataScope(AuthSubject operator, IamUserEntity target) {
        DataScopeLevel scope = operator.dataScope();
        if (scope == DataScopeLevel.ALL) {
            return;
        }
        if (scope == DataScopeLevel.SELF_ONLY) {
            if (!Objects.equals(target.getId(), operator.userId())) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "当前角色仅允许操作本人账号，无权越权访问他人数据");
            }
            return;
        }
        if (Objects.equals(target.getId(), operator.userId())) {
            return;
        }
        Set<Long> allowedDepts = operator.accessibleDeptIds();
        if (target.getDepartmentId() == null || allowedDepts == null
                || !allowedDepts.contains(target.getDepartmentId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "无权操作当前数据权限范围之外的部门用户");
        }
    }

    private void assertTargetDepartmentAllowed(AuthSubject operator, Long targetTenantId, Long targetDeptId) {
        if (targetDeptId == null) {
            return;
        }
        if (departmentMapper != null) {
            long safeTenant = targetTenantId == null ? 0L : targetTenantId;
            Long deptMatched = departmentMapper.selectCount(new LambdaQueryWrapper<IamDepartmentEntity>()
                    .eq(IamDepartmentEntity::getId, targetDeptId)
                    .eq(IamDepartmentEntity::getTenantId, safeTenant));
            if (deptMatched == null || deptMatched == 0L) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "指定的部门不存在或不属于当前租户: " + targetDeptId);
            }
        }
        DataScopeLevel scope = operator.dataScope();
        if (scope == DataScopeLevel.ALL) {
            return;
        }
        if (scope == DataScopeLevel.SELF_ONLY) {
            if (!Objects.equals(targetDeptId, operator.departmentId())) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "无权将用户分配到当前数据权限范围之外的部门");
            }
            return;
        }
        Set<Long> allowedDepts = operator.accessibleDeptIds();
        if (allowedDepts == null || !allowedDepts.contains(targetDeptId)) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "无权将用户分配到当前数据权限范围之外的部门");
        }
    }

    private void validatePositionIds(Long targetTenantId, List<Long> positionIds) {
        if (positionMapper == null || positionIds == null || positionIds.isEmpty()) {
            return;
        }
        List<Long> distinctIds = positionIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return;
        }
        long safeTenant = targetTenantId == null ? 0L : targetTenantId;
        Long matched = positionMapper.selectCount(new LambdaQueryWrapper<IamPositionEntity>()
                .in(IamPositionEntity::getId, distinctIds)
                .eq(IamPositionEntity::getTenantId, safeTenant));
        if (matched == null || matched < distinctIds.size()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "存在无效或不属于当前租户的岗位 ID");
        }
    }

    private String validateUserStatus(String rawStatus, String defaultStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return defaultStatus;
        }
        String normalized = rawStatus.trim().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"DISABLED".equals(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法账号状态（仅支持 ACTIVE / DISABLED）: " + rawStatus);
        }
        return normalized;
    }

    private void assertBuiltinAdminKeepsSuperAdminRole(IamUserEntity entity, List<Long> nextRoleIds) {
        if (entity == null || !"admin".equalsIgnoreCase(entity.getUsername()) || roleMapper == null) {
            return;
        }
        long tenantId = entity.getTenantId() == null ? 0L : entity.getTenantId();
        if (tenantId != 0L) {
            return;
        }
        List<Long> distinctIds = nextRoleIds == null
                ? List.of() : nextRoleIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止剥离内置超级管理员账号的 SUPER_ADMIN 角色");
        }
        List<IamRoleEntity> assignedRoles = roleMapper.selectList(
                new LambdaQueryWrapper<IamRoleEntity>().in(IamRoleEntity::getId, distinctIds));
        boolean stillSuperAdmin = assignedRoles != null && assignedRoles.stream()
                .anyMatch(r -> "SUPER_ADMIN".equalsIgnoreCase(r.getRoleCode()));
        if (!stillSuperAdmin) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止剥离内置超级管理员账号的 SUPER_ADMIN 角色");
        }
    }

    private Long resolveTargetTenantId(AuthSubject operator) {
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

    /**
     * 垂直提权防护：校验分配给目标用户的全部角色均归属当前租户，禁止非平台超管分配
     * {@code SUPER_ADMIN} 或权限/数据范围超出自身持有的角色，且禁止操作人在编辑自身时追加角色。
     */
    private void validateAssignableRoles(AuthSubject operator,
                                         Long targetTenantId,
                                         List<Long> roleIds,
                                         Long targetUserId,
                                         Long targetDeptId) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        List<Long> distinctRoleIds = roleIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctRoleIds.isEmpty()) {
            return;
        }
        boolean platformSuperAdmin = operator.isPlatformSuperAdmin();
        if (!platformSuperAdmin && targetUserId != null && Objects.equals(targetUserId, operator.userId())) {
            Set<Long> currentOwnRoleIds = userRoleMapper.selectList(
                            new LambdaQueryWrapper<IamUserRoleEntity>()
                                    .eq(IamUserRoleEntity::getUserId, operator.userId()))
                    .stream()
                    .map(IamUserRoleEntity::getRoleId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            if (!currentOwnRoleIds.containsAll(distinctRoleIds)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止通过用户编辑接口为自身追加或提升角色权限");
            }
        }
        if (roleMapper == null) {
            return;
        }

        List<IamRoleEntity> roles = roleMapper.selectList(
                new LambdaQueryWrapper<IamRoleEntity>().in(IamRoleEntity::getId, distinctRoleIds));
        Map<Long, IamRoleEntity> roleById = new HashMap<>();
        if (roles != null) {
            for (IamRoleEntity role : roles) {
                if (role.getId() != null) {
                    roleById.put(role.getId(), role);
                }
            }
        }
        long safeTargetTenant = targetTenantId == null ? 0L : targetTenantId;
        for (Long roleId : distinctRoleIds) {
            IamRoleEntity role = roleById.get(roleId);
            if (role == null) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "指定的角色不存在或不属于当前租户: " + roleId);
            }
            long roleTenant = role.getTenantId() == null ? 0L : role.getTenantId();
            if (roleTenant != safeTargetTenant) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止跨租户分配其他租户的角色: " + roleId);
            }
            if ("SUPER_ADMIN".equalsIgnoreCase(role.getRoleCode())
                    && (!platformSuperAdmin || safeTargetTenant != 0L)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "仅平台超级管理员允许在平台租户内分配 SUPER_ADMIN 角色");
            }
        }

        if (platformSuperAdmin) {
            return;
        }

        DataScopeLevel operatorScope = operator.dataScope() == null ? DataScopeLevel.SELF_ONLY : operator.dataScope();
        Set<Long> operatorAccessibleDepts = operator.accessibleDeptIds() == null
                ? Collections.emptySet() : operator.accessibleDeptIds();
        for (IamRoleEntity role : roleById.values()) {
            DataScopeLevel roleScope = parseDataScopeSafely(role.getDataScope());
            if (roleScope.isBroaderThan(operatorScope)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止分配数据权限范围超出当前操作人的角色: " + role.getRoleCode());
            }
            if (roleScope == DataScopeLevel.DEPT_ONLY && operatorScope != DataScopeLevel.ALL
                    && targetDeptId != null && !operatorAccessibleDepts.contains(targetDeptId)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止为当前操作人无权访问部门的账号分配 DEPT_ONLY 角色: " + role.getRoleCode());
            }
            if (roleScope == DataScopeLevel.DEPT_AND_CHILDREN && operatorScope != DataScopeLevel.ALL
                    && targetDeptId != null) {
                Set<Long> expandedSubtree = expandDepartmentSubtree(targetDeptId, safeTargetTenant);
                if (!operatorAccessibleDepts.containsAll(expandedSubtree)) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止分配在目标部门展开子树后超出当前操作人可访问范围的 DEPT_AND_CHILDREN 角色: "
                                    + role.getRoleCode());
                }
            }
            if (roleScope == DataScopeLevel.CUSTOM && operatorScope != DataScopeLevel.ALL && roleDeptMapper != null) {
                List<Long> roleDeptIds = roleDeptMapper.selectList(
                                new LambdaQueryWrapper<IamRoleDeptEntity>()
                                        .eq(IamRoleDeptEntity::getRoleId, role.getId()))
                        .stream()
                        .map(IamRoleDeptEntity::getDepartmentId)
                        .filter(Objects::nonNull)
                        .toList();
                if (!operatorAccessibleDepts.containsAll(roleDeptIds)) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止分配包含当前操作人无权访问部门的自定义数据权限角色: " + role.getRoleCode());
                }
            }
        }

        if (rolePermissionMapper != null && permissionMapper != null) {
            Set<String> operatorPerms = operator.permissions() == null
                    ? Collections.emptySet() : Set.copyOf(operator.permissions());
            List<Long> permIds = rolePermissionMapper.selectList(
                            new LambdaQueryWrapper<IamRolePermissionEntity>()
                                    .in(IamRolePermissionEntity::getRoleId, distinctRoleIds))
                    .stream()
                    .map(IamRolePermissionEntity::getPermissionId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (!permIds.isEmpty()) {
                List<IamPermissionEntity> perms = permissionMapper.selectList(
                        new LambdaQueryWrapper<IamPermissionEntity>()
                                .in(IamPermissionEntity::getId, permIds)
                                .eq(IamPermissionEntity::getStatus, "ACTIVE"));
                if (perms != null) {
                    for (IamPermissionEntity perm : perms) {
                        if (perm.getPermCode() != null && !perm.getPermCode().isBlank()
                                && !operatorPerms.contains(perm.getPermCode())) {
                            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                                    "禁止分配包含当前操作人未持有权限的角色（越权权限=" + perm.getPermCode() + "）");
                        }
                    }
                }
            }
        }
    }

    private void assertCanManageTargetUser(AuthSubject operator, IamUserEntity target) {
        if (operator.isPlatformSuperAdmin() || roleMapper == null
                || Objects.equals(operator.userId(), target.getId())) {
            return;
        }
        List<Long> targetRoleIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<IamUserRoleEntity>().eq(IamUserRoleEntity::getUserId, target.getId()))
                .stream()
                .map(IamUserRoleEntity::getRoleId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (targetRoleIds.isEmpty()) {
            return;
        }
        List<IamRoleEntity> targetRoles = roleMapper.selectList(
                new LambdaQueryWrapper<IamRoleEntity>().in(IamRoleEntity::getId, targetRoleIds));
        if (targetRoles == null || targetRoles.isEmpty()) {
            return;
        }
        if (targetRoles.stream().anyMatch(r -> "SUPER_ADMIN".equalsIgnoreCase(r.getRoleCode()))) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止非平台超级管理员操作超级管理员账号");
        }
        // 越级接管防护：目标用户绑定的全部角色（含临时停用角色，防止停用窗口期被低权账号接管密码）均不得超过操作人权限边界
        DataScopeLevel operatorScope = operator.dataScope() == null ? DataScopeLevel.SELF_ONLY : operator.dataScope();
        Set<Long> operatorAccessibleDepts = operator.accessibleDeptIds() == null
                ? Collections.emptySet() : operator.accessibleDeptIds();
        for (IamRoleEntity role : targetRoles) {
            DataScopeLevel roleScope = parseDataScopeSafely(role.getDataScope());
            if (roleScope.isBroaderThan(operatorScope)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止操作权限范围高于当前操作人的账号");
            }
            if (roleScope == DataScopeLevel.DEPT_ONLY && operatorScope != DataScopeLevel.ALL
                    && target.getDepartmentId() != null && !operatorAccessibleDepts.contains(target.getDepartmentId())) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止操作权限范围不可比于当前操作人的账号");
            }
            if (roleScope == DataScopeLevel.DEPT_AND_CHILDREN && operatorScope != DataScopeLevel.ALL
                    && target.getDepartmentId() != null) {
                long targetTenant = target.getTenantId() == null ? resolveTargetTenantId(operator) : target.getTenantId();
                Set<Long> expandedSubtree = expandDepartmentSubtree(target.getDepartmentId(), targetTenant);
                if (!operatorAccessibleDepts.containsAll(expandedSubtree)) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止操作部门子树数据权限范围超出当前操作人的账号");
                }
            }
            if (roleScope == DataScopeLevel.CUSTOM && operatorScope != DataScopeLevel.ALL && roleDeptMapper != null) {
                List<Long> roleDeptIds = roleDeptMapper.selectList(
                                new LambdaQueryWrapper<IamRoleDeptEntity>()
                                        .eq(IamRoleDeptEntity::getRoleId, role.getId()))
                        .stream()
                        .map(IamRoleDeptEntity::getDepartmentId)
                        .filter(Objects::nonNull)
                        .toList();
                if (!operatorAccessibleDepts.containsAll(roleDeptIds)) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止操作权限范围高于当前操作人的账号");
                }
            }
        }
        if (rolePermissionMapper != null && permissionMapper != null && !targetRoles.isEmpty()) {
            List<Long> allRoleIds = targetRoles.stream().map(IamRoleEntity::getId).filter(Objects::nonNull).toList();
            if (!allRoleIds.isEmpty()) {
                Set<String> operatorPerms = operator.permissions() == null
                        ? Collections.emptySet() : Set.copyOf(operator.permissions());
                List<Long> targetPermIds = rolePermissionMapper.selectList(
                                new LambdaQueryWrapper<IamRolePermissionEntity>()
                                        .in(IamRolePermissionEntity::getRoleId, allRoleIds))
                        .stream()
                        .map(IamRolePermissionEntity::getPermissionId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
                if (!targetPermIds.isEmpty()) {
                    List<IamPermissionEntity> perms = permissionMapper.selectList(
                            new LambdaQueryWrapper<IamPermissionEntity>()
                                    .in(IamPermissionEntity::getId, targetPermIds)
                                    .eq(IamPermissionEntity::getStatus, "ACTIVE"));
                    if (perms != null) {
                        for (IamPermissionEntity perm : perms) {
                            if (perm.getPermCode() != null && !perm.getPermCode().isBlank()
                                    && !operatorPerms.contains(perm.getPermCode())) {
                                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                                        "禁止操作权限范围高于当前操作人的账号");
                            }
                        }
                    }
                }
            }
        }
    }

    private void validateUsernameFormat(String normalizedUsername) {
        if (normalizedUsername.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "登录账号不能为空");
        }
        if (normalizedUsername.indexOf('\'') >= 0 || normalizedUsername.indexOf('\\') >= 0
                || normalizedUsername.indexOf('\0') >= 0 || normalizedUsername.indexOf('\r') >= 0
                || normalizedUsername.indexOf('\n') >= 0) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "登录账号不能包含单引号、反斜杠或控制字符");
        }
    }

    private void refreshActiveSessionSafely(Long userId) {
        if (userId == null) {
            return;
        }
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
            // 非 Web 单元测试环境下忽略 Sa-Token 上下文异常
        }
    }

    private void assertExistingRolesAllowedForDepartment(AuthSubject operator,
                                                         Long targetTenantId,
                                                         Long targetUserId,
                                                         Long newDeptId) {
        if (operator.isPlatformSuperAdmin() || roleMapper == null || newDeptId == null || targetUserId == null) {
            return;
        }
        DataScopeLevel operatorScope = operator.dataScope() == null ? DataScopeLevel.SELF_ONLY : operator.dataScope();
        if (operatorScope == DataScopeLevel.ALL) {
            return;
        }
        List<Long> boundRoleIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<IamUserRoleEntity>().eq(IamUserRoleEntity::getUserId, targetUserId))
                .stream()
                .map(IamUserRoleEntity::getRoleId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (boundRoleIds.isEmpty()) {
            return;
        }
        List<IamRoleEntity> boundRoles = roleMapper.selectList(
                new LambdaQueryWrapper<IamRoleEntity>().in(IamRoleEntity::getId, boundRoleIds));
        if (boundRoles == null || boundRoles.isEmpty()) {
            return;
        }
        Set<Long> operatorAccessibleDepts = operator.accessibleDeptIds() == null
                ? Collections.emptySet() : operator.accessibleDeptIds();
        long safeTenant = targetTenantId == null ? 0L : targetTenantId;
        for (IamRoleEntity role : boundRoles) {
            DataScopeLevel roleScope = parseDataScopeSafely(role.getDataScope());
            if (roleScope == DataScopeLevel.DEPT_ONLY && !operatorAccessibleDepts.contains(newDeptId)) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止将持有 DEPT_ONLY 角色的账号调入当前操作人无权访问的部门");
            }
            if (roleScope == DataScopeLevel.DEPT_AND_CHILDREN) {
                Set<Long> expandedSubtree = expandDepartmentSubtree(newDeptId, safeTenant);
                if (!operatorAccessibleDepts.containsAll(expandedSubtree)) {
                    throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                            "禁止将持有 DEPT_AND_CHILDREN 角色的账号调入包含未授权子部门的上级部门（防数据权限子树扩张）");
                }
            }
        }
    }

    private Set<Long> expandDepartmentSubtree(Long deptId, long targetTenantId) {
        if (deptId == null) {
            return Collections.emptySet();
        }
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

    private void kickoutSafely(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            StpUtil.kickout(userId);
        } catch (Exception ignored) {
            // 非 Web 单元测试环境下忽略 Sa-Token 上下文异常
        }
    }

    private void replaceUserRoles(Long userId, Long tenantId, List<Long> roleIds) {
        userRoleMapper.delete(new LambdaQueryWrapper<IamUserRoleEntity>().eq(IamUserRoleEntity::getUserId, userId));
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        for (Long roleId : roleIds.stream().distinct().toList()) {
            IamUserRoleEntity rel = new IamUserRoleEntity();
            rel.setTenantId(tenantId == null ? 0L : tenantId);
            rel.setUserId(userId);
            rel.setRoleId(roleId);
            userRoleMapper.insert(rel);
        }
    }

    private void replaceUserPositions(Long userId, Long tenantId, List<Long> positionIds) {
        if (userPositionMapper == null) {
            return;
        }
        userPositionMapper.delete(new LambdaQueryWrapper<IamUserPositionEntity>()
                .eq(IamUserPositionEntity::getUserId, userId));
        if (positionIds == null || positionIds.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (Long posId : positionIds.stream().filter(Objects::nonNull).distinct().toList()) {
            IamUserPositionEntity rel = new IamUserPositionEntity();
            rel.setTenantId(tenantId == null ? 0L : tenantId);
            rel.setUserId(userId);
            rel.setPositionId(posId);
            rel.setCreatedAt(now);
            userPositionMapper.insert(rel);
        }
    }

    private Map<Long, List<Long>> batchLoadRoleIds(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<Long>> map = new HashMap<>();
        List<IamUserRoleEntity> relations = userRoleMapper.selectList(
                new LambdaQueryWrapper<IamUserRoleEntity>().in(IamUserRoleEntity::getUserId, userIds));
        for (IamUserRoleEntity rel : relations) {
            map.computeIfAbsent(rel.getUserId(), k -> new ArrayList<>()).add(rel.getRoleId());
        }
        return map;
    }

    private Map<Long, List<Long>> batchLoadPositionIds(List<Long> userIds) {
        if (userPositionMapper == null || userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<Long>> map = new HashMap<>();
        List<IamUserPositionEntity> relations = userPositionMapper.selectList(
                new LambdaQueryWrapper<IamUserPositionEntity>().in(IamUserPositionEntity::getUserId, userIds));
        for (IamUserPositionEntity rel : relations) {
            map.computeIfAbsent(rel.getUserId(), k -> new ArrayList<>()).add(rel.getPositionId());
        }
        return map;
    }

    private Map<Long, String> batchLoadDepartmentNames(Set<Long> deptIds) {
        if (departmentMapper == null || deptIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>();
        List<IamDepartmentEntity> depts = departmentMapper.selectList(
                new LambdaQueryWrapper<IamDepartmentEntity>().in(IamDepartmentEntity::getId, deptIds));
        for (IamDepartmentEntity dept : depts) {
            map.put(dept.getId(), dept.getDeptName() == null ? "" : dept.getDeptName());
        }
        return map;
    }

    private UserSummary toSummary(IamUserEntity entity) {
        List<Long> roleIds = userRoleMapper.selectList(
                        new LambdaQueryWrapper<IamUserRoleEntity>().eq(IamUserRoleEntity::getUserId, entity.getId()))
                .stream()
                .map(IamUserRoleEntity::getRoleId)
                .toList();
        List<Long> positionIds = userPositionMapper == null
                ? Collections.emptyList()
                : userPositionMapper.selectList(
                                new LambdaQueryWrapper<IamUserPositionEntity>()
                                        .eq(IamUserPositionEntity::getUserId, entity.getId()))
                        .stream()
                        .map(IamUserPositionEntity::getPositionId)
                        .toList();
        String deptName = "";
        if (departmentMapper != null && entity.getDepartmentId() != null) {
            IamDepartmentEntity dept = departmentMapper.selectById(entity.getDepartmentId());
            if (dept != null && dept.getDeptName() != null) {
                deptName = dept.getDeptName();
            }
        }
        return toSummary(entity, deptName, roleIds, positionIds);
    }

    private UserSummary toSummary(IamUserEntity entity,
                                  String departmentName,
                                  List<Long> roleIds,
                                  List<Long> positionIds) {
        return new UserSummary(
                entity.getId(),
                entity.getUsername(),
                entity.getDisplayName(),
                entity.getEmail(),
                maskDecryptedPhone(entity.getPhoneEncrypted()),
                entity.getDepartmentId(),
                departmentName,
                entity.getStatus(),
                roleIds,
                positionIds,
                entity.getCreatedAt()
        );
    }

    private String maskDecryptedPhone(String encrypted) {
        if (encrypted == null || encrypted.isBlank()) {
            return "";
        }
        try {
            String plain = SmCryptoToolkit.sm4DecryptCbc(encrypted, securityProperties.getFieldSm4Key());
            if (plain.length() >= 7) {
                return plain.substring(0, 3) + "****" + plain.substring(plain.length() - 4);
            }
            return "****";
        } catch (Exception ex) {
            return "****";
        }
    }

    private void recordAudit(AuthSubject operator, Long tenantId, String action, String method, String path, String detail) {
        long safeTenant = tenantId != null ? tenantId : (operator.tenantId() == null ? 0L : operator.tenantId());
        identityDirectory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                safeTenant, operator.userId(), operator.username(),
                "IAM_USER", action, method, path, "internal", true, detail));
    }

    public record UserSummary(
            Long id,
            String username,
            String displayName,
            @Sensitive(value = SensitiveStrategy.EMAIL, bypassRoles = {"SUPER_ADMIN"}) String email,
            String phoneMasked,
            Long departmentId,
            String departmentName,
            String status,
            List<Long> roleIds,
            List<Long> positionIds,
            LocalDateTime createdAt
    ) {
        /** 向后兼容的 9 参数构造器。 */
        public UserSummary(Long id, String username, String displayName, String email, String phoneMasked,
                           Long departmentId, String status, List<Long> roleIds, LocalDateTime createdAt) {
            this(id, username, displayName, email, phoneMasked, departmentId, "", status,
                    roleIds, Collections.emptyList(), createdAt);
        }
    }

    public record CreateUserCommand(
            String username,
            String password,
            String displayName,
            String email,
            String phone,
            Long departmentId,
            String status,
            List<Long> roleIds,
            List<Long> positionIds
    ) {
        /** 向后兼容的 8 参数构造器。 */
        public CreateUserCommand(String username, String password, String displayName, String email,
                                 String phone, Long departmentId, String status, List<Long> roleIds) {
            this(username, password, displayName, email, phone, departmentId, status, roleIds, Collections.emptyList());
        }
    }

    public record UpdateUserCommand(
            String displayName,
            String email,
            String phone,
            Long departmentId,
            String status,
            List<Long> roleIds,
            List<Long> positionIds
    ) {
        /** 向后兼容的 6 参数构造器。 */
        public UpdateUserCommand(String displayName, String email, String phone,
                                 Long departmentId, String status, List<Long> roleIds) {
            this(displayName, email, phone, departmentId, status, roleIds, null);
        }

        public List<Long> roleIdsOrEmpty() {
            return roleIds == null ? Collections.emptyList() : roleIds;
        }
    }

    public record UserImportResult(
            int created,
            int updated,
            int skipped,
            int total
    ) {
    }
}
