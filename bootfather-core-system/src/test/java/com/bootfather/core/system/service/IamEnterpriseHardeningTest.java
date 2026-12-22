package com.bootfather.core.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.PasswordPolicyValidator;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.framework.sensitive.SensitiveMaskingContext;
import com.bootfather.core.system.domain.IamAuditLogEntity;
import com.bootfather.core.system.domain.IamDepartmentEntity;
import com.bootfather.core.system.domain.IamLoginRecordEntity;
import com.bootfather.core.system.domain.IamPermissionEntity;
import com.bootfather.core.system.domain.IamPositionEntity;
import com.bootfather.core.system.domain.IamRoleDeptEntity;
import com.bootfather.core.system.domain.IamRoleEntity;
import com.bootfather.core.system.domain.IamRolePermissionEntity;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.domain.IamUserPositionEntity;
import com.bootfather.core.system.domain.IamUserRoleEntity;
import com.bootfather.core.system.mapper.IamAuditLogMapper;
import com.bootfather.core.system.mapper.IamDepartmentMapper;
import com.bootfather.core.system.mapper.IamLoginRecordMapper;
import com.bootfather.core.system.mapper.IamPermissionMapper;
import com.bootfather.core.system.mapper.IamPositionMapper;
import com.bootfather.core.system.mapper.IamRoleDeptMapper;
import com.bootfather.core.system.mapper.IamRoleMapper;
import com.bootfather.core.system.mapper.IamRolePermissionMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import com.bootfather.core.system.mapper.IamUserPositionMapper;
import com.bootfather.core.system.mapper.IamUserRoleMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BootFather v1.1.0 核心 IAM 安全加固、CUSTOM 数据权限、配额、N+1 消除、组织树级联与审计导出单元测试。
 */
class IamEnterpriseHardeningTest {

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("IamUserService enforces IDOR DataScope checks, tenant user quota, positions, and batch N+1 loading")
    void userServiceEnforcesIdorQuotaPositionsAndBatchLoading() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamUserPositionMapper userPositionMapper = mock(IamUserPositionMapper.class);
        IamDepartmentMapper deptMapper = mock(IamDepartmentMapper.class);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        TenantLifecycleSeam lifecycle = mock(TenantLifecycleSeam.class);
        ObjectProvider<TenantLifecycleSeam> lifecycleProvider = mock(ObjectProvider.class);
        when(lifecycleProvider.getIfAvailable()).thenReturn(lifecycle);

        SecurityBaselineProperties secProps = new SecurityBaselineProperties();
        IamUserService service = new IamUserService(
                userMapper, userRoleMapper, new PasswordPolicyValidator(secProps),
                secProps, directory, userPositionMapper, deptMapper, lifecycleProvider);

        AuthSubject deptLead = new AuthSubject(
                401L, "eng_lead", "研发主管", 1001L, 101L, Set.of(101L),
                List.of("DEPT_MANAGER"), List.of("iam:user:read", "iam:user:write"),
                DataScopeLevel.DEPT_AND_CHILDREN, "WEB");

        IamUserEntity otherDeptUser = new IamUserEntity();
        otherDeptUser.setId(402L);
        otherDeptUser.setTenantId(1001L);
        otherDeptUser.setUsername("fin_staff");
        otherDeptUser.setDepartmentId(102L);
        when(userMapper.selectById(402L)).thenReturn(otherDeptUser);

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(deptLead);

            // 1. IDOR: eng_lead (dept 101) cannot update, delete, or reset password of fin_staff (dept 102)
            assertThatThrownBy(() -> service.updateUser(402L, new IamUserService.UpdateUserCommand(
                    "篡改名", "a@b.com", null, 102L, "ACTIVE", List.of(), List.of())))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            assertThatThrownBy(() -> service.deleteUser(402L))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            assertThatThrownBy(() -> service.resetUserPassword(402L, "ValidPass@2026!"))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 2. Tenant user quota enforcement on createUser
            when(deptMapper.selectCount(any())).thenReturn(1L);
            when(lifecycle.getMaxUsersQuota(1001L)).thenReturn(Optional.of(5));
            when(userMapper.selectCount(any())).thenReturn(5L);
            assertThatThrownBy(() -> service.createUser(new IamUserService.CreateUserCommand(
                    "new_dev", "ValidPass@2026!", "新人", "n@b.com", null, 101L, "ACTIVE", List.of(202L), List.of(150L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT);

            // 3. Batch loading in pageUsers executes single IN query per table (eliminating N+1)
            IamUserEntity u1 = new IamUserEntity();
            u1.setId(501L);
            u1.setUsername("dev1");
            u1.setDisplayName("开发1");
            u1.setDepartmentId(101L);
            u1.setStatus("ACTIVE");
            IamUserEntity u2 = new IamUserEntity();
            u2.setId(502L);
            u2.setUsername("dev2");
            u2.setDisplayName("开发2");
            u2.setDepartmentId(101L);
            u2.setStatus("ACTIVE");
            Page<IamUserEntity> page = new Page<>(1, 20);
            page.setRecords(List.of(u1, u2));
            page.setTotal(2);
            when(userMapper.selectPage(any(), any())).thenReturn(page);

            IamUserRoleEntity ur = new IamUserRoleEntity();
            ur.setUserId(501L);
            ur.setRoleId(201L);
            when(userRoleMapper.selectList(any())).thenReturn(List.of(ur));

            IamUserPositionEntity up = new IamUserPositionEntity();
            up.setUserId(501L);
            up.setPositionId(150L);
            when(userPositionMapper.selectList(any())).thenReturn(List.of(up));

            IamDepartmentEntity d101 = new IamDepartmentEntity();
            d101.setId(101L);
            d101.setDeptName("研发中心");
            when(deptMapper.selectList(any())).thenReturn(List.of(d101));

            var result = service.pageUsers(new PageQuery(), null);
            assertThat(result.items()).hasSize(2);
            assertThat(result.items().get(0).departmentName()).isEqualTo("研发中心");
            assertThat(result.items().get(0).roleIds()).containsExactly(201L);
            assertThat(result.items().get(0).positionIds()).containsExactly(150L);
            verify(userRoleMapper, times(1)).selectList(any());
            verify(userPositionMapper, times(1)).selectList(any());
            verify(deptMapper, times(1)).selectList(any());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("SystemIdentityDirectoryAdapter resolves CUSTOM depts, intersects tenant packages, and logs browser/os/duration")
    void directoryAdapterSupportsCustomScopePackagesAndRichAuditFields() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamPermissionMapper permissionMapper = mock(IamPermissionMapper.class);
        IamDepartmentMapper departmentMapper = mock(IamDepartmentMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamRolePermissionMapper rolePermissionMapper = mock(IamRolePermissionMapper.class);
        IamAuditLogMapper auditLogMapper = mock(IamAuditLogMapper.class);
        IamLoginRecordMapper loginRecordMapper = mock(IamLoginRecordMapper.class);
        IamRoleDeptMapper roleDeptMapper = mock(IamRoleDeptMapper.class);
        TenantLifecycleSeam lifecycle = mock(TenantLifecycleSeam.class);
        ObjectProvider<TenantLifecycleSeam> lifecycleProvider = mock(ObjectProvider.class);
        when(lifecycleProvider.getIfAvailable()).thenReturn(lifecycle);

        SystemIdentityDirectoryAdapter adapter = new SystemIdentityDirectoryAdapter(
                userMapper, roleMapper, permissionMapper, departmentMapper, userRoleMapper,
                rolePermissionMapper, auditLogMapper, loginRecordMapper, roleDeptMapper, lifecycleProvider);

        IamUserEntity user = new IamUserEntity();
        user.setId(700L);
        user.setTenantId(1001L);
        user.setUsername("acme_mgr");
        user.setDisplayName("星火主管");
        user.setDepartmentId(101L);
        user.setStatus("ACTIVE");
        when(userMapper.selectById(700L)).thenReturn(user);

        IamUserRoleEntity ur = new IamUserRoleEntity();
        ur.setUserId(700L);
        ur.setRoleId(210L);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(ur));

        IamRoleEntity customRole = new IamRoleEntity();
        customRole.setId(210L);
        customRole.setRoleCode("CUSTOM_MGR");
        customRole.setDataScope("CUSTOM");
        customRole.setStatus("ACTIVE");
        when(roleMapper.selectList(any())).thenReturn(List.of(customRole));

        IamRoleDeptEntity rd1 = new IamRoleDeptEntity();
        rd1.setRoleId(210L);
        rd1.setDepartmentId(105L);
        IamRoleDeptEntity rd2 = new IamRoleDeptEntity();
        rd2.setRoleId(210L);
        rd2.setDepartmentId(108L);
        when(roleDeptMapper.selectList(any())).thenReturn(List.of(rd1, rd2));

        // Package restricts tenant 1001 to permission 301 only (302 must be pruned)
        when(lifecycle.getPackagePermissionIds(1001L)).thenReturn(Optional.of(List.of(301L)));
        IamRolePermissionEntity rp1 = new IamRolePermissionEntity();
        rp1.setRoleId(210L);
        rp1.setPermissionId(301L);
        IamRolePermissionEntity rp2 = new IamRolePermissionEntity();
        rp2.setRoleId(210L);
        rp2.setPermissionId(302L);
        when(rolePermissionMapper.selectList(any())).thenReturn(List.of(rp1, rp2));

        IamPermissionEntity perm301 = new IamPermissionEntity();
        perm301.setId(301L);
        perm301.setPermCode("iam:user:read");
        perm301.setStatus("ACTIVE");
        when(permissionMapper.selectList(any())).thenReturn(List.of(perm301));

        assertThat(adapter.findDisplayNameById(700L)).contains("星火主管");
        assertThat(adapter.getCustomDepartmentIds(700L)).containsExactlyInAnyOrder(105L, 108L);
        assertThat(adapter.resolveAccessibleDepartmentIds(700L, 101L, DataScopeLevel.CUSTOM))
                .containsExactlyInAnyOrder(105L, 108L);
        assertThat(adapter.loadPermissionCodes(700L)).containsExactly("iam:user:read");

        var loadedSubject = adapter.loadSubjectByUserId(700L).orElseThrow();
        assertThat(loadedSubject.accessibleDeptIds()).containsExactlyInAnyOrder(105L, 108L);
        assertThat(loadedSubject.dataScope()).isEqualTo(DataScopeLevel.CUSTOM);

        // Verify browser, osName, and durationMs persistence
        adapter.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                1001L, "acme_mgr", "WEB", "10.0.0.1", "Mozilla/5.0 Chrome/134",
                "Chrome", "macOS", true, "登录成功"));
        ArgumentCaptor<IamLoginRecordEntity> loginCaptor = ArgumentCaptor.forClass(IamLoginRecordEntity.class);
        verify(loginRecordMapper).insert(loginCaptor.capture());
        assertThat(loginCaptor.getValue().getBrowser()).isEqualTo("Chrome");
        assertThat(loginCaptor.getValue().getOsName()).isEqualTo("macOS");

        adapter.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                1001L, 700L, "acme_mgr", "IAM_USER", "CREATE", "POST", "/api/v1/system/users",
                "10.0.0.1", true, 48L, "创建用户"));
        ArgumentCaptor<IamAuditLogEntity> auditCaptor = ArgumentCaptor.forClass(IamAuditLogEntity.class);
        verify(auditLogMapper).insert(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getDurationMs()).isEqualTo(48L);
    }

    @Test
    @DisplayName("IamDepartmentService blocks cycles, cascades descendant ancestors on reparent, and blocks deleting occupied dept")
    void departmentServiceEnforcesCycleGuardCascadeAndOccupiedCheck() {
        IamDepartmentMapper deptMapper = mock(IamDepartmentMapper.class);
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamDepartmentService service = new IamDepartmentService(deptMapper, userMapper);

        IamDepartmentEntity eng = new IamDepartmentEntity();
        eng.setId(101L);
        eng.setParentId(100L);
        eng.setAncestors("0,100");
        eng.setDeptCode("ENG");
        eng.setDeptName("研发部");

        IamDepartmentEntity sub = new IamDepartmentEntity();
        sub.setId(103L);
        sub.setParentId(101L);
        sub.setAncestors("0,100,101");
        sub.setDeptCode("ENG_AI");
        sub.setDeptName("AI 研发组");

        IamDepartmentEntity newParent = new IamDepartmentEntity();
        newParent.setId(102L);
        newParent.setParentId(100L);
        newParent.setAncestors("0,100");
        newParent.setDeptCode("OPS");
        newParent.setDeptName("运营中心");

        when(deptMapper.selectById(101L)).thenReturn(eng);
        when(deptMapper.selectById(103L)).thenReturn(sub);
        when(deptMapper.selectById(102L)).thenReturn(newParent);

        // 1. Self-parent cycle rejected
        assertThatThrownBy(() -> service.updateDepartment(101L,
                new IamDepartmentService.SaveDepartmentCommand(101L, "ENG", "研发部", null, 1, "ACTIVE")))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("自身");

        // 2. Descendant cycle rejected (moving 101 under its child 103)
        assertThatThrownBy(() -> service.updateDepartment(101L,
                new IamDepartmentService.SaveDepartmentCommand(103L, "ENG", "研发部", null, 1, "ACTIVE")))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("循环引用");

        // 3. Valid reparent (moving 101 under 102) cascades ancestors update to descendant 103
        when(deptMapper.selectList(any())).thenReturn(List.of(sub));
        service.updateDepartment(101L,
                new IamDepartmentService.SaveDepartmentCommand(102L, "ENG", "研发部", null, 1, "ACTIVE"));
        assertThat(eng.getAncestors()).isEqualTo("0,100,102");
        assertThat(sub.getAncestors()).isEqualTo("0,100,102,101");
        verify(deptMapper).updateById(sub);

        // 4. Delete blocked if active users remain in department
        when(deptMapper.selectCount(any())).thenReturn(0L);
        when(userMapper.selectCount(any())).thenReturn(2L);
        assertThatThrownBy(() -> service.deleteDepartment(101L))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT);
    }

    @Test
    @DisplayName("IamPositionService blocks deletion while users remain bound in bf_iam_user_position")
    void positionServiceBlocksDeleteWhenUsersBound() {
        IamPositionMapper posMapper = mock(IamPositionMapper.class);
        IamUserPositionMapper userPosMapper = mock(IamUserPositionMapper.class);
        IamPositionService service = new IamPositionService(posMapper, userPosMapper);

        IamPositionEntity pos = new IamPositionEntity();
        pos.setId(150L);
        pos.setPositionCode("ARCH");
        when(posMapper.selectById(150L)).thenReturn(pos);
        when(userPosMapper.selectCount(any())).thenReturn(3L);

        assertThatThrownBy(() -> service.deletePosition(150L))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT);
    }

    @Test
    @DisplayName("IamPermissionService builds arbitrary N-level recursive navigation trees for non-super-admin users")
    void permissionServiceBuildsDeepNLevelTreeRecursively() {
        IamPermissionMapper mapper = mock(IamPermissionMapper.class);
        IamPermissionService service = new IamPermissionService(mapper);

        IamPermissionEntity lv1 = perm(1L, 0L, "root", "DIRECTORY");
        IamPermissionEntity lv2 = perm(2L, 1L, "sub1", "DIRECTORY");
        IamPermissionEntity lv3 = perm(3L, 2L, "sub2", "DIRECTORY");
        IamPermissionEntity lv4 = perm(4L, 3L, "deep:leaf:read", "MENU");
        IamPermissionEntity hidden = perm(5L, 1L, "secret:read", "MENU");
        when(mapper.selectList(any())).thenReturn(List.of(lv1, lv2, lv3, lv4, hidden));

        AuthSubject staff = new AuthSubject(
                402L, "fin_staff", "专员", 0L, 102L, Set.of(102L),
                List.of("STAFF_MEMBER"), List.of("deep:leaf:read"), DataScopeLevel.SELF_ONLY, "WEB");

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(staff);
            List<IamPermissionService.PermissionNode> tree = service.myNavigationTree();
            assertThat(tree).hasSize(1);
            assertThat(tree.get(0).id()).isEqualTo(1L);
            assertThat(tree.get(0).children()).hasSize(1);
            assertThat(tree.get(0).children().get(0).id()).isEqualTo(2L);
            assertThat(tree.get(0).children().get(0).children()).hasSize(1);
            assertThat(tree.get(0).children().get(0).children().get(0).id()).isEqualTo(3L);
            assertThat(tree.get(0).children().get(0).children().get(0).children()).hasSize(1);
            assertThat(tree.get(0).children().get(0).children().get(0).children().get(0).permCode())
                    .isEqualTo("deep:leaf:read");
        }
    }

    @Test
    @DisplayName("SystemTenantBootstrapAdapter provisions root HQ dept, TENANT_ADMIN role, and admin user + syncs package pruning")
    void systemTenantBootstrapProvisionsAndSyncsPackage() {
        IamDepartmentMapper deptMapper = mock(IamDepartmentMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamPermissionMapper permMapper = mock(IamPermissionMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);

        doAnswer(inv -> {
            ((IamDepartmentEntity) inv.getArgument(0)).setId(9001L);
            return 1;
        }).when(deptMapper).insert(any(IamDepartmentEntity.class));
        doAnswer(inv -> {
            ((IamRoleEntity) inv.getArgument(0)).setId(9002L);
            return 1;
        }).when(roleMapper).insert(any(IamRoleEntity.class));
        doAnswer(inv -> {
            ((IamUserEntity) inv.getArgument(0)).setId(9003L);
            return 1;
        }).when(userMapper).insert(any(IamUserEntity.class));

        SystemTenantBootstrapAdapter adapter = new SystemTenantBootstrapAdapter(
                deptMapper, roleMapper, permMapper, rolePermMapper, userMapper, userRoleMapper, null);

        TenantLifecycleSeam.BootstrapResult res = adapter.provisionTenantAdmin(
                2001L, "STAR", "星辰科技", null, null, List.of(300L, 301L));

        assertThat(res.rootDepartmentId()).isEqualTo(9001L);
        assertThat(res.adminRoleId()).isEqualTo(9002L);
        assertThat(res.adminUserId()).isEqualTo(9003L);
        assertThat(res.adminUsername()).isEqualTo("star_admin");
        verify(rolePermMapper, times(2)).insert(any(IamRolePermissionEntity.class));
        verify(userRoleMapper, times(1)).insert(any(IamUserRoleEntity.class));

        IamRoleEntity existingRole = new IamRoleEntity();
        existingRole.setId(9002L);
        when(roleMapper.selectList(any())).thenReturn(List.of(existingRole));
        adapter.syncTenantPackagePermissions(2001L, List.of(300L));
        verify(rolePermMapper, times(1)).delete(any());
    }

    @Test
    @DisplayName("IamAuditService exports operation audits as valid FastExcel .xlsx bytes")
    void auditServiceExportsOperationLogsToExcel() {
        IamAuditLogMapper auditMapper = mock(IamAuditLogMapper.class);
        IamLoginRecordMapper loginMapper = mock(IamLoginRecordMapper.class);
        IamAuditLogEntity log = new IamAuditLogEntity();
        log.setOperatorName("admin");
        log.setModule("IAM_USER");
        log.setAction("CREATE_USER");
        log.setHttpMethod("POST");
        log.setRequestPath("/api/v1/system/users");
        log.setClientIp("127.0.0.1");
        log.setSuccess(1);
        log.setDurationMs(35L);
        log.setDetail("创建测试账号");
        log.setCreatedAt(LocalDateTime.now());
        when(auditMapper.selectList(any())).thenReturn(List.of(log));

        IamAuditService service = new IamAuditService(auditMapper, loginMapper);
        byte[] xlsx = service.exportOperationAuditsToExcel(null, "IAM_USER", true, null, null);
        assertThat(xlsx).isNotEmpty();
        assertThat(xlsx[0]).isEqualTo((byte) 'P');
        assertThat(xlsx[1]).isEqualTo((byte) 'K');
    }

    @Test
    @DisplayName("IamRoleService persists CUSTOM role department bindings and batch-loads listRoles without N+1")
    void roleServicePersistsCustomDeptsAndBatchLoadsList() {
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        IamRoleDeptMapper roleDeptMapper = mock(IamRoleDeptMapper.class);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        IamRoleService service = new IamRoleService(roleMapper, rolePermMapper, directory, roleDeptMapper);

        AuthSubject admin = new AuthSubject(
                400L, "admin", "超管", 0L, 100L, Set.of(100L),
                List.of("SUPER_ADMIN"), List.of("iam:role:write"), DataScopeLevel.ALL, "WEB");

        when(roleMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((IamRoleEntity) inv.getArgument(0)).setId(215L);
            return 1;
        }).when(roleMapper).insert(any(IamRoleEntity.class));

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(admin);

            service.createRole(new IamRoleService.SaveRoleCommand(
                    "REGION_MGR", "大区经理", "CUSTOM", "ACTIVE", "自定义大区",
                    List.of(301L), List.of(101L, 102L)));
            verify(roleDeptMapper, times(2)).insert(any(IamRoleDeptEntity.class));
        }

        // Batch-load listRoles across 2 roles triggers only 1 selectList per junction table
        IamRoleEntity r1 = new IamRoleEntity();
        r1.setId(215L);
        r1.setRoleCode("REGION_MGR");
        r1.setDataScope("CUSTOM");
        IamRoleEntity r2 = new IamRoleEntity();
        r2.setId(216L);
        r2.setRoleCode("VIEWER");
        r2.setDataScope("SELF_ONLY");
        when(roleMapper.selectList(any())).thenReturn(List.of(r1, r2));

        IamRolePermissionEntity rp = new IamRolePermissionEntity();
        rp.setRoleId(215L);
        rp.setPermissionId(301L);
        when(rolePermMapper.selectList(any())).thenReturn(List.of(rp));

        IamRoleDeptEntity rd = new IamRoleDeptEntity();
        rd.setRoleId(215L);
        rd.setDepartmentId(101L);
        when(roleDeptMapper.selectList(any())).thenReturn(List.of(rd));

        List<IamRoleService.RoleSummary> roles = service.listRoles();
        assertThat(roles).hasSize(2);
        assertThat(roles.get(0).permissionIds()).containsExactly(301L);
        assertThat(roles.get(0).customDeptIds()).containsExactly(101L);
        assertThat(roles.get(1).customDeptIds()).isEmpty();
    }

    @Test
    @DisplayName("IamUserService.UserSummary masks email for non-SUPER_ADMIN viewers and exposes raw email for SUPER_ADMIN")
    void userSummaryEmailMasksForNonSuperAdmin() {
        IamUserService.UserSummary summary = new IamUserService.UserSummary(
                401L, "eng_lead", "研发主管", "lead.zhang@bootfather.com", "139****1234",
                101L, "研发中心", "ACTIVE", List.of(201L), List.of(151L), null);
        tools.jackson.databind.json.JsonMapper mapper = tools.jackson.databind.json.JsonMapper.builder().build();

        String staffJson = SensitiveMaskingContext.executeWithRoles(
                Set.of("DEPT_MANAGER"), () -> mapper.writeValueAsString(summary));
        assertThat(mapper.readTree(staffJson).path("email").asString()).isEqualTo("le***@bootfather.com");

        String adminJson = SensitiveMaskingContext.executeWithRoles(
                Set.of("SUPER_ADMIN"), () -> mapper.writeValueAsString(summary));
        assertThat(mapper.readTree(adminJson).path("email").asString()).isEqualTo("lead.zhang@bootfather.com");
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("IamUserService blocks vertical privilege escalation, preserves masked email, and kicks disabled/deleted users")
    void userServiceBlocksPrivilegeEscalationPreservesMaskedEmailAndKicksRevokedUsers() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        IamPermissionMapper permMapper = mock(IamPermissionMapper.class);
        IamRoleDeptMapper roleDeptMapper = mock(IamRoleDeptMapper.class);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        SecurityBaselineProperties secProps = new SecurityBaselineProperties();
        PasswordPolicyValidator pwdValidator = new PasswordPolicyValidator(secProps);

        IamUserService service = new IamUserService(
                userMapper, userRoleMapper, pwdValidator, secProps, directory,
                null, null, null, roleMapper, rolePermMapper, permMapper, roleDeptMapper);

        AuthSubject deptLead = new AuthSubject(
                401L, "eng_lead", "研发主管", 0L, 101L, Set.of(101L),
                List.of("DEPT_MANAGER"), List.of("iam:user:read", "iam:user:write"),
                DataScopeLevel.DEPT_AND_CHILDREN, "WEB");

        IamRoleEntity superAdminRole = new IamRoleEntity();
        superAdminRole.setId(200L);
        superAdminRole.setTenantId(0L);
        superAdminRole.setRoleCode("SUPER_ADMIN");
        superAdminRole.setDataScope("ALL");

        IamRoleEntity highPermRole = new IamRoleEntity();
        highPermRole.setId(205L);
        highPermRole.setTenantId(0L);
        highPermRole.setRoleCode("TENANT_OPERATOR");
        highPermRole.setDataScope("DEPT_ONLY");

        IamRoleEntity staffRole = new IamRoleEntity();
        staffRole.setId(202L);
        staffRole.setTenantId(0L);
        staffRole.setRoleCode("STAFF_MEMBER");
        staffRole.setDataScope("SELF_ONLY");

        IamUserEntity deptMember = new IamUserEntity();
        deptMember.setId(411L);
        deptMember.setTenantId(0L);
        deptMember.setUsername("dev_member");
        deptMember.setDisplayName("研发成员");
        deptMember.setEmail("dev.member@bootfather.com");
        deptMember.setDepartmentId(101L);
        deptMember.setStatus("ACTIVE");
        when(userMapper.selectById(411L)).thenReturn(deptMember);

        IamUserEntity selfEntity = new IamUserEntity();
        selfEntity.setId(401L);
        selfEntity.setTenantId(0L);
        selfEntity.setUsername("eng_lead");
        selfEntity.setDepartmentId(101L);
        selfEntity.setStatus("ACTIVE");
        when(userMapper.selectById(401L)).thenReturn(selfEntity);

        IamUserRoleEntity leadOwnRel = new IamUserRoleEntity();
        leadOwnRel.setUserId(401L);
        leadOwnRel.setRoleId(201L);

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class);
             MockedStatic<cn.dev33.satoken.stp.StpUtil> stp = mockStatic(cn.dev33.satoken.stp.StpUtil.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(deptLead);

            // 1. DEPT_MANAGER attempting to assign SUPER_ADMIN role on createUser -> 403 AUTH_FORBIDDEN
            when(roleMapper.selectList(any())).thenReturn(List.of(superAdminRole));
            assertThatThrownBy(() -> service.createUser(new IamUserService.CreateUserCommand(
                    "attacker", "ValidPass@2026!", "攻击者", "a@b.com", null, 101L, "ACTIVE", List.of(200L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 2. DEPT_MANAGER attempting to assign role with extra permission (tenant:manage:write) -> 403 AUTH_FORBIDDEN
            when(roleMapper.selectList(any())).thenReturn(List.of(highPermRole));
            IamRolePermissionEntity extraRp = new IamRolePermissionEntity();
            extraRp.setRoleId(205L);
            extraRp.setPermissionId(341L);
            when(rolePermMapper.selectList(any())).thenReturn(List.of(extraRp));
            IamPermissionEntity extraPerm = perm(341L, 0L, "tenant:manage:write", "BUTTON");
            when(permMapper.selectList(any())).thenReturn(List.of(extraPerm));
            assertThatThrownBy(() -> service.createUser(new IamUserService.CreateUserCommand(
                    "attacker2", "ValidPass@2026!", "攻击者2", "a2@b.com", null, 101L, "ACTIVE", List.of(205L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 3. Self-update trying to escalate own roleIds -> 403 AUTH_FORBIDDEN
            when(userRoleMapper.selectList(any())).thenReturn(List.of(leadOwnRel));
            when(roleMapper.selectList(any())).thenReturn(List.of(staffRole));
            assertThatThrownBy(() -> service.updateUser(401L, new IamUserService.UpdateUserCommand(
                    "研发主管", "lead@bootfather.com", null, 101L, "ACTIVE", List.of(201L, 202L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 4. Updating in-scope user with masked email preserves DB email; disabling triggers StpUtil.kickout
            when(userRoleMapper.selectList(any())).thenReturn(List.of());
            when(roleMapper.selectList(any())).thenReturn(List.of(staffRole));
            when(rolePermMapper.selectList(any())).thenReturn(List.of());
            IamUserService.UserSummary updated = service.updateUser(411L, new IamUserService.UpdateUserCommand(
                    "研发成员改名", "de***@bootfather.com", "138****0000", 101L, "DISABLED", List.of(202L)));
            assertThat(updated.email()).isEqualTo("dev.member@bootfather.com");
            stp.verify(() -> cn.dev33.satoken.stp.StpUtil.kickout(411L));

            // 5. Deleting in-scope user also triggers StpUtil.kickout
            service.deleteUser(411L);
            stp.verify(() -> cn.dev33.satoken.stp.StpUtil.kickout(411L), times(2));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("IamRoleService blocks sub-tenant SUPER_ADMIN creation and enforces TenantPackage + operator perm bounds")
    void roleServiceBlocksSubTenantSuperAdminAndPackageBypass() {
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        IamRoleDeptMapper roleDeptMapper = mock(IamRoleDeptMapper.class);
        IamPermissionMapper permMapper = mock(IamPermissionMapper.class);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        TenantLifecycleSeam lifecycle = mock(TenantLifecycleSeam.class);
        ObjectProvider<TenantLifecycleSeam> lifecycleProvider = mock(ObjectProvider.class);
        when(lifecycleProvider.getIfAvailable()).thenReturn(lifecycle);

        IamRoleService service = new IamRoleService(
                roleMapper, rolePermMapper, directory, roleDeptMapper, permMapper, lifecycleProvider);

        AuthSubject subTenantAdmin = new AuthSubject(
                701L, "acme_admin", "星火管理员", 1001L, 10L, Set.of(10L),
                List.of("TENANT_ADMIN"), List.of("iam:role:write", "iam:user:read"),
                DataScopeLevel.ALL, "WEB");

        when(lifecycle.currentExplicitTenantId()).thenReturn(Optional.of(1001L));
        when(lifecycle.getPackagePermissionIds(1001L)).thenReturn(Optional.of(List.of(301L, 302L)));

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(subTenantAdmin);

            // 1. Sub-tenant cannot create SUPER_ADMIN role
            assertThatThrownBy(() -> service.createRole(new IamRoleService.SaveRoleCommand(
                    "super_admin", "伪造超管", "ALL", "ACTIVE", "", List.of(301L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 2. Sub-tenant cannot assign permission outside TenantPackage (399 not in [301, 302])
            assertThatThrownBy(() -> service.createRole(new IamRoleService.SaveRoleCommand(
                    "CUSTOM_ROLE", "越界角色", "SELF_ONLY", "ACTIVE", "", List.of(399L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("IamPermissionService enforces platform tenant 0 writes, cycle guard, 404/child checks, and orphan cleanup")
    void permissionServiceEnforcesHardeningAndPlatformGuard() {
        IamPermissionMapper permMapper = mock(IamPermissionMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        ObjectProvider<IamRolePermissionMapper> rpProvider = mock(ObjectProvider.class);
        when(rpProvider.getIfAvailable()).thenReturn(rolePermMapper);
        IamPermissionService service = new IamPermissionService(permMapper, rpProvider, null);

        AuthSubject subTenantUser = new AuthSubject(
                702L, "acme_u", "星火用户", 1001L, 10L, Set.of(10L),
                List.of("TENANT_ADMIN"), List.of("iam:menu:write"), DataScopeLevel.ALL, "WEB");
        AuthSubject platformAdmin = new AuthSubject(
                400L, "admin", "平台超管", 0L, 100L, Set.of(100L),
                List.of("SUPER_ADMIN"), List.of("iam:menu:write"), DataScopeLevel.ALL, "WEB");

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            // Sub-tenant write rejected with 403
            ctx.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(subTenantUser));
            assertThatThrownBy(() -> service.createPermission(new IamPermissionService.SavePermissionCommand(
                    0L, "hack:menu", "越权菜单", "MENU", "/hack", "", "", 1, 1, "ACTIVE")))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // Platform admin tests: self-cycle blocked, permCode updated, delete 404/child/orphan cleanup
            ctx.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(platformAdmin));
            IamPermissionEntity node = perm(350L, 0L, "old:code", "MENU");
            when(permMapper.selectById(350L)).thenReturn(node);
            when(permMapper.selectCount(any())).thenReturn(0L);

            assertThatThrownBy(() -> service.updatePermission(350L, new IamPermissionService.SavePermissionCommand(
                    350L, "old:code", "自循环", "MENU", "/x", "", "", 1, 1, "ACTIVE")))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.BAD_REQUEST);

            IamPermissionService.PermissionNode updated = service.updatePermission(350L,
                    new IamPermissionService.SavePermissionCommand(
                            0L, "new:code", "更新菜单", "MENU", "/x", "", "", 1, 1, "ACTIVE"));
            assertThat(updated.permCode()).isEqualTo("new:code");

            when(permMapper.selectById(999L)).thenReturn(null);
            assertThatThrownBy(() -> service.deletePermission(999L))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.RESOURCE_NOT_FOUND);

            when(permMapper.selectCount(any())).thenReturn(2L);
            assertThatThrownBy(() -> service.deletePermission(350L))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT);

            when(permMapper.selectCount(any())).thenReturn(0L);
            service.deletePermission(350L);
            verify(rolePermMapper).delete(any());
            verify(permMapper).deleteById(350L);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("SystemIdentityDirectoryAdapter denies SUPER_ADMIN wildcard bypass for sub-tenants and SystemTenantBootstrapAdapter validates weak password")
    void directoryAdapterBlocksSubTenantSuperAdminAndBootstrapValidatesPassword() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamPermissionMapper permMapper = mock(IamPermissionMapper.class);
        IamDepartmentMapper deptMapper = mock(IamDepartmentMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        IamAuditLogMapper auditLogMapper = mock(IamAuditLogMapper.class);
        IamLoginRecordMapper loginRecordMapper = mock(IamLoginRecordMapper.class);

        SystemIdentityDirectoryAdapter adapter = new SystemIdentityDirectoryAdapter(
                userMapper, roleMapper, permMapper, deptMapper, userRoleMapper,
                rolePermMapper, auditLogMapper, loginRecordMapper);

        // Sub-tenant user (tenantId=1001) holding a spoofed SUPER_ADMIN role with SELF_ONLY dataScope
        IamUserEntity spoofUser = new IamUserEntity();
        spoofUser.setId(880L);
        spoofUser.setTenantId(1001L);
        spoofUser.setUsername("spoof_admin");
        spoofUser.setStatus("ACTIVE");
        when(userMapper.selectById(880L)).thenReturn(spoofUser);

        IamUserRoleEntity ur = new IamUserRoleEntity();
        ur.setUserId(880L);
        ur.setRoleId(299L);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(ur));

        IamRoleEntity spoofRole = new IamRoleEntity();
        spoofRole.setId(299L);
        spoofRole.setTenantId(1001L);
        spoofRole.setRoleCode("SUPER_ADMIN");
        spoofRole.setDataScope("SELF_ONLY");
        spoofRole.setStatus("ACTIVE");
        when(roleMapper.selectList(any())).thenReturn(List.of(spoofRole));
        when(rolePermMapper.selectList(any())).thenReturn(List.of());

        // Must NOT inherit all active permissions and must NOT auto-elevate DataScope to ALL
        assertThat(adapter.loadPermissionCodes(880L)).isEmpty();
        assertThat(adapter.resolveDataScope(880L)).isEqualTo(DataScopeLevel.SELF_ONLY);

        // SystemTenantBootstrapAdapter rejects weak custom adminPassword via PasswordPolicyValidator
        ObjectProvider<PasswordPolicyValidator> pwdProvider = mock(ObjectProvider.class);
        when(pwdProvider.getIfAvailable()).thenReturn(new PasswordPolicyValidator(new SecurityBaselineProperties()));
        SystemTenantBootstrapAdapter bootstrap = new SystemTenantBootstrapAdapter(
                deptMapper, roleMapper, permMapper, rolePermMapper, userMapper, userRoleMapper, null, pwdProvider);
        assertThatThrownBy(() -> bootstrap.provisionTenantAdmin(
                2009L, "WEAK", "弱口令租户", "weak_admin", "123456", List.of(300L)))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_WEAK_PASSWORD);
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("v1.2.2 hardening: blocks CUSTOM dept escalation, higher-priv role/user takeover, bound role delete, and sub-tenant tenant:manage:*")
    void v122IamHardeningBlocksCustomDeptEscalationHigherRoleTakeoverAndSubTenantTenantPerms() {
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        IamRoleDeptMapper roleDeptMapper = mock(IamRoleDeptMapper.class);
        IamPermissionMapper permMapper = mock(IamPermissionMapper.class);
        IamDepartmentMapper deptMapper = mock(IamDepartmentMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamAuditLogMapper auditLogMapper = mock(IamAuditLogMapper.class);
        IamLoginRecordMapper loginRecordMapper = mock(IamLoginRecordMapper.class);
        TenantLifecycleSeam lifecycle = mock(TenantLifecycleSeam.class);
        ObjectProvider<TenantLifecycleSeam> lifecycleProvider = mock(ObjectProvider.class);
        when(lifecycleProvider.getIfAvailable()).thenReturn(lifecycle);

        IamRoleService roleService = new IamRoleService(
                roleMapper, rolePermMapper, mock(IdentityDirectorySeam.class), roleDeptMapper,
                permMapper, lifecycleProvider, deptMapper, userRoleMapper);

        AuthSubject deptLead = new AuthSubject(
                401L, "eng_lead", "研发主管", 1001L, 101L, Set.of(101L),
                List.of("DEPT_MANAGER"), List.of("iam:role:read", "iam:role:write", "iam:user:write"),
                DataScopeLevel.DEPT_AND_CHILDREN, "WEB");

        when(deptMapper.selectCount(any())).thenReturn(1L);

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(deptLead);
            ctx.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(deptLead));

            // 1. CUSTOM role requesting out-of-scope dept 102 is blocked with AUTH_FORBIDDEN
            assertThatThrownBy(() -> roleService.createRole(new IamRoleService.SaveRoleCommand(
                    "CUSTOM_HACK", "越权自定义角色", "CUSTOM", "ACTIVE", "", List.of(), List.of(102L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 1b. Cross-tenant / nonexistent dept ID is blocked with BAD_REQUEST
            when(deptMapper.selectCount(any())).thenReturn(0L);
            assertThatThrownBy(() -> roleService.createRole(new IamRoleService.SaveRoleCommand(
                    "CUSTOM_GHOST", "跨租户部门角色", "CUSTOM", "ACTIVE", "", List.of(), List.of(9999L))))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.BAD_REQUEST);

            // 2. Low-priv operator cannot update or delete TENANT_ADMIN (ALL scope)
            IamRoleEntity tenantAdminRole = new IamRoleEntity();
            tenantAdminRole.setId(200L);
            tenantAdminRole.setRoleCode("TENANT_ADMIN");
            tenantAdminRole.setRoleName("租户管理员");
            tenantAdminRole.setDataScope("ALL");
            tenantAdminRole.setStatus("ACTIVE");
            when(roleMapper.selectById(200L)).thenReturn(tenantAdminRole);
            when(rolePermMapper.selectList(any())).thenReturn(List.of());

            assertThatThrownBy(() -> roleService.updateRole(200L, new IamRoleService.SaveRoleCommand(
                    "TENANT_ADMIN", "被篡改", "SELF_ONLY", "ACTIVE", "", List.of(), List.of())))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 3. Deleting a role still bound to users returns 409 RESOURCE_CONFLICT
            IamRoleEntity customRole = new IamRoleEntity();
            customRole.setId(210L);
            customRole.setRoleCode("TEAM_STAFF");
            customRole.setDataScope("SELF_ONLY");
            customRole.setStatus("ACTIVE");
            when(roleMapper.selectById(210L)).thenReturn(customRole);
            when(userRoleMapper.selectCount(any())).thenReturn(2L);
            assertThatThrownBy(() -> roleService.deleteRole(210L))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT);
        }

        // 4. Multi-role CUSTOM(105) + SELF_ONLY(userDept=101) MUST NOT leak dept 101, and sub-tenant tenant:manage:* stripped
        SystemIdentityDirectoryAdapter adapter = new SystemIdentityDirectoryAdapter(
                userMapper, roleMapper, permMapper, deptMapper, userRoleMapper,
                rolePermMapper, auditLogMapper, loginRecordMapper, roleDeptMapper, lifecycleProvider);
        IamUserEntity multiRoleUser = new IamUserEntity();
        multiRoleUser.setId(777L);
        multiRoleUser.setTenantId(1001L);
        multiRoleUser.setUsername("multi_user");
        multiRoleUser.setDepartmentId(101L);
        multiRoleUser.setStatus("ACTIVE");
        when(userMapper.selectById(777L)).thenReturn(multiRoleUser);

        IamUserRoleEntity urCustom = new IamUserRoleEntity();
        urCustom.setUserId(777L);
        urCustom.setRoleId(211L);
        IamUserRoleEntity urSelf = new IamUserRoleEntity();
        urSelf.setUserId(777L);
        urSelf.setRoleId(212L);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(urCustom, urSelf));

        IamRoleEntity rCustom = new IamRoleEntity();
        rCustom.setId(211L);
        rCustom.setRoleCode("CUSTOM_VIEW");
        rCustom.setDataScope("CUSTOM");
        rCustom.setStatus("ACTIVE");
        IamRoleEntity rSelf = new IamRoleEntity();
        rSelf.setId(212L);
        rSelf.setRoleCode("STAFF_MEMBER");
        rSelf.setDataScope("SELF_ONLY");
        rSelf.setStatus("ACTIVE");
        when(roleMapper.selectList(any())).thenReturn(List.of(rCustom, rSelf));

        IamRoleDeptEntity rd105 = new IamRoleDeptEntity();
        rd105.setRoleId(211L);
        rd105.setDepartmentId(105L);
        when(roleDeptMapper.selectList(any())).thenReturn(List.of(rd105));

        IamRolePermissionEntity rpTenant = new IamRolePermissionEntity();
        rpTenant.setRoleId(211L);
        rpTenant.setPermissionId(901L);
        IamRolePermissionEntity rpUser = new IamRolePermissionEntity();
        rpUser.setRoleId(211L);
        rpUser.setPermissionId(902L);
        when(rolePermMapper.selectList(any())).thenReturn(List.of(rpTenant, rpUser));
        when(lifecycle.getPackagePermissionIds(1001L)).thenReturn(Optional.empty());
        when(permMapper.selectList(any())).thenReturn(List.of(
                perm(901L, 0L, "tenant:manage:write", "BUTTON"),
                perm(902L, 0L, "iam:user:read", "BUTTON")
        ));

        assertThat(adapter.resolveAccessibleDepartmentIds(777L, 101L, DataScopeLevel.CUSTOM))
                .containsExactly(105L);
        assertThat(adapter.loadPermissionCodes(777L))
                .containsExactly("iam:user:read")
                .doesNotContain("tenant:manage:write");
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("v1.2.7 hardening: blocks multi-role DEPT_AND_CHILDREN + CUSTOM subtree escalation in user, dept, and role management")
    void blocksDeptAndChildrenPlusCustomSubtreeEscalation() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamDepartmentMapper deptMapper = mock(IamDepartmentMapper.class);
        IamRoleMapper roleMapper = mock(IamRoleMapper.class);
        IamRolePermissionMapper rolePermMapper = mock(IamRolePermissionMapper.class);
        IamPermissionMapper permMapper = mock(IamPermissionMapper.class);
        IamRoleDeptMapper roleDeptMapper = mock(IamRoleDeptMapper.class);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        ObjectProvider<TenantLifecycleSeam> lifecycleProvider = mock(ObjectProvider.class);
        when(lifecycleProvider.getIfAvailable()).thenReturn(null);

        // Org tree: 100 (HQ) -> 102 (Finance) -> 104 (Payroll); leaf 103 (Team).
        // Operator (userId=500, dept=103) has DEPT_AND_CHILDREN({103}) + CUSTOM({102}) -> accessible={102, 103}, 104 forbidden.
        AuthSubject operator = new AuthSubject(
                500L, "hybrid_mgr", "混合范围主管", 1001L, 103L, Set.of(102L, 103L),
                List.of("DEPT_MGR", "FIN_VIEW"),
                List.of("iam:user:write", "iam:dept:write", "iam:role:write"),
                DataScopeLevel.DEPT_AND_CHILDREN, "WEB");

        IamDepartmentEntity dept102 = new IamDepartmentEntity();
        dept102.setId(102L);
        dept102.setTenantId(1001L);
        dept102.setParentId(100L);
        dept102.setAncestors("0,100");
        dept102.setStatus("ACTIVE");

        IamDepartmentEntity dept103 = new IamDepartmentEntity();
        dept103.setId(103L);
        dept103.setTenantId(1001L);
        dept103.setParentId(100L);
        dept103.setAncestors("0,100");
        dept103.setStatus("ACTIVE");

        IamDepartmentEntity dept104 = new IamDepartmentEntity();
        dept104.setId(104L);
        dept104.setTenantId(1001L);
        dept104.setParentId(102L);
        dept104.setAncestors("0,100,102");
        dept104.setStatus("ACTIVE");

        when(directory.resolveAccessibleDepartmentIds(102L, DataScopeLevel.DEPT_AND_CHILDREN))
                .thenReturn(Set.of(102L, 104L));
        when(directory.resolveAccessibleDepartmentIds(103L, DataScopeLevel.DEPT_AND_CHILDREN))
                .thenReturn(Set.of(103L));
        when(deptMapper.selectCount(any())).thenReturn(1L);
        when(deptMapper.selectById(102L)).thenReturn(dept102);
        when(deptMapper.selectById(103L)).thenReturn(dept103);
        when(deptMapper.selectList(any())).thenReturn(List.of(dept104));

        IamRoleEntity deptChildrenRole = new IamRoleEntity();
        deptChildrenRole.setId(301L);
        deptChildrenRole.setTenantId(1001L);
        deptChildrenRole.setRoleCode("DEPT_MGR");
        deptChildrenRole.setDataScope("DEPT_AND_CHILDREN");
        deptChildrenRole.setStatus("ACTIVE");

        IamUserEntity selfUser = new IamUserEntity();
        selfUser.setId(500L);
        selfUser.setTenantId(1001L);
        selfUser.setUsername("hybrid_mgr");
        selfUser.setDepartmentId(103L);
        selfUser.setStatus("ACTIVE");

        IamUserEntity dept102Head = new IamUserEntity();
        dept102Head.setId(501L);
        dept102Head.setTenantId(1001L);
        dept102Head.setUsername("fin_head");
        dept102Head.setDepartmentId(102L);
        dept102Head.setStatus("ACTIVE");

        IamUserRoleEntity selfBinding = new IamUserRoleEntity();
        selfBinding.setUserId(500L);
        selfBinding.setRoleId(301L);
        IamUserRoleEntity headBinding = new IamUserRoleEntity();
        headBinding.setUserId(501L);
        headBinding.setRoleId(301L);

        when(userMapper.selectById(500L)).thenReturn(selfUser);
        when(userMapper.selectById(501L)).thenReturn(dept102Head);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(selfBinding));
        when(roleMapper.selectList(any())).thenReturn(List.of(deptChildrenRole));
        when(rolePermMapper.selectList(any())).thenReturn(List.of());

        SecurityBaselineProperties secProps = new SecurityBaselineProperties();
        IamUserService userService = new IamUserService(
                userMapper, userRoleMapper, new PasswordPolicyValidator(secProps),
                secProps, directory, null, deptMapper, lifecycleProvider,
                roleMapper, rolePermMapper, permMapper, roleDeptMapper, null);
        IamDepartmentService deptService = new IamDepartmentService(deptMapper);
        IamRoleService roleService = new IamRoleService(
                roleMapper, rolePermMapper, directory, roleDeptMapper, permMapper,
                lifecycleProvider, deptMapper, userRoleMapper, userMapper);

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(operator);
            ctx.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(operator));

            // 1. Self-escalation: moving self from dept 103 -> dept 102 without changing roleIds MUST be blocked
            assertThatThrownBy(() -> userService.updateUser(500L, new IamUserService.UpdateUserCommand(
                    "混合范围主管", "h@b.com", null, 102L, "ACTIVE", null, null)))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 2. Creating a new user in dept 102 with DEPT_AND_CHILDREN role MUST be blocked
            assertThatThrownBy(() -> userService.createUser(new IamUserService.CreateUserCommand(
                    "fin_puppet", "ValidPass@2026!", "傀儡", "p@b.com", null, 102L, "ACTIVE",
                    List.of(301L), List.of())))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 3. Account takeover of dept 102 head (who holds DEPT_AND_CHILDREN over {102, 104}) MUST be blocked
            when(userRoleMapper.selectList(any())).thenReturn(List.of(headBinding));
            assertThatThrownBy(() -> userService.resetUserPassword(501L, "ValidPass@2026!"))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 4. Reparenting dept 102 (which has unauthorized child 104) under dept 103 MUST be blocked
            assertThatThrownBy(() -> deptService.updateDepartment(102L, new IamDepartmentService.SaveDepartmentCommand(
                    103L, "FIN", "财务部", "张财务", 2, "ACTIVE")))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);

            // 5. Upgrading a SELF_ONLY role bound to dept 102 user up to DEPT_AND_CHILDREN MUST be blocked
            IamRoleEntity staffRole = new IamRoleEntity();
            staffRole.setId(302L);
            staffRole.setTenantId(1001L);
            staffRole.setRoleCode("FIN_STAFF");
            staffRole.setRoleName("财务专员");
            staffRole.setDataScope("SELF_ONLY");
            staffRole.setStatus("ACTIVE");
            when(roleMapper.selectById(302L)).thenReturn(staffRole);
            when(userMapper.selectList(any())).thenReturn(List.of(dept102Head));
            assertThatThrownBy(() -> roleService.updateRole(302L, new IamRoleService.SaveRoleCommand(
                    "FIN_STAFF", "财务专员", "DEPT_AND_CHILDREN", "ACTIVE", "", List.of(), List.of())))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
        }
    }

    private IamPermissionEntity perm(Long id, Long parentId, String code, String type) {
        IamPermissionEntity p = new IamPermissionEntity();
        p.setId(id);
        p.setParentId(parentId);
        p.setPermCode(code);
        p.setPermName(code);
        p.setPermType(type);
        p.setSortOrder(1);
        p.setVisible(1);
        p.setStatus("ACTIVE");
        return p;
    }
}
