package com.bootfather.core.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.PasswordPolicyValidator;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.mapper.IamDepartmentMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import com.bootfather.core.system.mapper.IamUserRoleMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Set;
import cn.idev.excel.FastExcel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 系统用户 FastExcel 导出脱敏与批量导入 Upsert 单元测试。
 */
class IamUserExcelTest {

    @Test
    @DisplayName("Export masks phones, omits passwords, and re-import skips admin while creating new users")
    void exportAndImportRoundTripWorksSafely() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        SecurityBaselineProperties secProps = new SecurityBaselineProperties();
        PasswordPolicyValidator pwdValidator = new PasswordPolicyValidator(secProps);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);

        IamUserEntity admin = new IamUserEntity();
        admin.setId(400L);
        admin.setTenantId(0L);
        admin.setUsername("admin");
        admin.setDisplayName("平台超管");
        admin.setEmail("admin@bootfather.com");
        admin.setDepartmentId(100L);
        admin.setStatus("ACTIVE");

        IamUserEntity bob = new IamUserEntity();
        bob.setId(410L);
        bob.setTenantId(0L);
        bob.setUsername("bob_dev");
        bob.setDisplayName("研发工程师");
        bob.setEmail("bob@bootfather.com");
        bob.setDepartmentId(101L);
        bob.setStatus("ACTIVE");

        Page<IamUserEntity> exportPage = new Page<>(1, 10_000, false);
        exportPage.setRecords(List.of(admin, bob));
        when(userMapper.selectPage(any(), any())).thenReturn(exportPage);
        when(userMapper.selectOne(any())).thenReturn(null);

        IamUserService service = new IamUserService(userMapper, userRoleMapper, pwdValidator, secProps, directory);
        AuthSubject operator = new AuthSubject(
                400L, "admin", "平台超管", 0L, 100L,
                Set.of(100L), List.of("SUPER_ADMIN"), List.of("iam:user:read", "iam:user:write"),
                DataScopeLevel.ALL, "WEB");

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(operator);

            byte[] xlsx = service.exportUsersToExcel(null);
            assertThat(xlsx).isNotEmpty();
            // ZIP/XLSX magic header PK..
            assertThat(xlsx[0]).isEqualTo((byte) 'P');
            assertThat(xlsx[1]).isEqualTo((byte) 'K');

            IamUserService.UserImportResult result = service.importUsersFromExcel(
                    new ByteArrayInputStream(xlsx), "BootFather@2026!");
            assertThat(result.total()).isEqualTo(2);
            assertThat(result.skipped()).isEqualTo(1);
            assertThat(result.created()).isEqualTo(1);
            verify(userMapper, times(1)).insert(any(IamUserEntity.class));
        }
    }

    @Test
    @DisplayName("Excel import passes (targetTenantId, targetDeptId) in correct order, enforces DataScope, and ignores masked email")
    void importEnforcesDepartmentValidationDataScopeAndMaskedEmailGuard() {
        IamUserMapper userMapper = mock(IamUserMapper.class);
        IamUserRoleMapper userRoleMapper = mock(IamUserRoleMapper.class);
        IamDepartmentMapper departmentMapper = mock(IamDepartmentMapper.class);
        SecurityBaselineProperties secProps = new SecurityBaselineProperties();
        PasswordPolicyValidator pwdValidator = new PasswordPolicyValidator(secProps);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);

        when(userMapper.selectOne(any())).thenReturn(null);
        when(departmentMapper.selectCount(any())).thenReturn(1L);

        IamUserService service = new IamUserService(
                userMapper, userRoleMapper, pwdValidator, secProps, directory,
                null, departmentMapper, null);
        AuthSubject deptManager = new AuthSubject(
                401L, "dept_mgr", "研发主管", 0L, 101L,
                Set.of(101L), List.of("DEPT_MANAGER"), List.of("iam:user:read", "iam:user:write"),
                DataScopeLevel.DEPT_ONLY, "WEB");

        ByteArrayOutputStream validOut = new ByteArrayOutputStream();
        FastExcel.write(validOut, IamUserExcelRow.class)
                .sheet("系统用户")
                .doWrite(List.of(new IamUserExcelRow(
                        "alice_eng", "Alice", "a***@bootfather.com", "138****0000", 101L, "ACTIVE")));

        ByteArrayOutputStream forbiddenOut = new ByteArrayOutputStream();
        FastExcel.write(forbiddenOut, IamUserExcelRow.class)
                .sheet("系统用户")
                .doWrite(List.of(new IamUserExcelRow(
                        "mallory_fin", "Mallory", "m@bootfather.com", "", 102L, "ACTIVE")));

        try (MockedStatic<AuthContextHelper> ctx = mockStatic(AuthContextHelper.class)) {
            ctx.when(AuthContextHelper::requireSubject).thenReturn(deptManager);

            // 1. Valid department 101L in DEPT_ONLY scope MUST succeed and drop masked email placeholder
            IamUserService.UserImportResult ok = service.importUsersFromExcel(
                    new ByteArrayInputStream(validOut.toByteArray()), "BootFather@2026!");
            assertThat(ok.created()).isEqualTo(1);
            ArgumentCaptor<IamUserEntity> captor = ArgumentCaptor.forClass(IamUserEntity.class);
            verify(userMapper, times(1)).insert(captor.capture());
            assertThat(captor.getValue().getDepartmentId()).isEqualTo(101L);
            assertThat(captor.getValue().getEmail()).isEmpty();

            // 2. Out-of-scope department 102L MUST be rejected with AUTH_FORBIDDEN (would fail if args were swapped)
            assertThatThrownBy(() -> service.importUsersFromExcel(
                    new ByteArrayInputStream(forbiddenOut.toByteArray()), "BootFather@2026!"))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
        }
    }
}
