package com.bootfather.core.tenant;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.framework.sensitive.SensitiveMaskingContext;
import com.bootfather.core.tenant.config.TenantProperties;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.core.tenant.domain.TenantAccountEntity;
import com.bootfather.core.tenant.domain.TenantPackageEntity;
import com.bootfather.core.tenant.filter.TenantResolutionFilter;
import com.bootfather.core.tenant.mapper.TenantAccountMapper;
import com.bootfather.core.tenant.mapper.TenantPackageMapper;
import com.bootfather.core.tenant.service.DefaultTenantLifecycleAdapter;
import com.bootfather.core.tenant.service.TenantAccountService;
import com.bootfather.core.tenant.service.TenantPackageService;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 租户生命周期校验、菜单套餐同步与新租户自动初始化单元测试。
 */
class TenantLifecycleAndPackageTest {

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("DefaultTenantLifecycleAdapter blocks suspended/expired tenants and exposes quotas & packages")
    void lifecycleAdapterEnforcesStatusAndExpiry() {
        TenantAccountMapper accountMapper = mock(TenantAccountMapper.class);
        TenantPackageMapper packageMapper = mock(TenantPackageMapper.class);
        TenantPackageService pkgService = new TenantPackageService(packageMapper, accountMapper, null, null);
        DefaultTenantLifecycleAdapter adapter = new DefaultTenantLifecycleAdapter(accountMapper, pkgService);

        // Tenant 0 missing in DB passes safely
        when(accountMapper.selectById(0L)).thenReturn(null);
        adapter.assertTenantActive(0L);
        assertThat(adapter.getPackagePermissionIds(0L)).isEmpty();

        // Active tenant passes and exposes quota & package perms
        TenantAccountEntity active = new TenantAccountEntity();
        active.setId(1001L);
        active.setStatus("ACTIVE");
        active.setMaxUsers(50);
        active.setPackageId(1021L);
        active.setExpireAt(LocalDateTime.now().plusDays(30));
        when(accountMapper.selectById(1001L)).thenReturn(active);

        TenantPackageEntity pkg = new TenantPackageEntity();
        pkg.setId(1021L);
        pkg.setPermissionIdsJson("[300,301,302]");
        when(packageMapper.selectById(1021L)).thenReturn(pkg);

        adapter.assertTenantActive(1001L);
        assertThat(adapter.getMaxUsersQuota(1001L)).contains(50);
        assertThat(adapter.getPackagePermissionIds(1001L)).contains(List.of(300L, 301L, 302L));

        // Suspended tenant rejected with TENANT_SUSPENDED
        TenantAccountEntity suspended = new TenantAccountEntity();
        suspended.setId(1002L);
        suspended.setStatus("SUSPENDED");
        when(accountMapper.selectById(1002L)).thenReturn(suspended);
        assertThatThrownBy(() -> adapter.assertTenantActive(1002L))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.TENANT_SUSPENDED);

        // Expired tenant rejected with TENANT_SUSPENDED
        TenantAccountEntity expired = new TenantAccountEntity();
        expired.setId(1003L);
        expired.setStatus("ACTIVE");
        expired.setExpireAt(LocalDateTime.now().minusMinutes(5));
        when(accountMapper.selectById(1003L)).thenReturn(expired);
        assertThatThrownBy(() -> adapter.assertTenantActive(1003L))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.TENANT_SUSPENDED);
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("TenantResolutionFilter blocks suspended tenant APIs while keeping /api/v1/tenants and /api/v1/public accessible")
    void resolutionFilterEnforcesActiveStatusWithSafeSkips() throws Exception {
        TenantLifecycleSeam seam = mock(TenantLifecycleSeam.class);
        ObjectProvider<TenantLifecycleSeam> seamProvider = mock(ObjectProvider.class);
        when(seamProvider.getIfAvailable()).thenReturn(seam);
        doAnswer(inv -> {
            if (Long.valueOf(1002L).equals(inv.getArgument(0))) {
                throw new BootFatherException(StandardErrorCode.TENANT_SUSPENDED, "租户已停用");
            }
            return null;
        }).when(seam).assertTenantActive(any());

        TenantResolutionFilter filter = new TenantResolutionFilter(
                new TenantProperties(), new ObjectMapper(), seamProvider);
        AuthSubject suspendedUser = new AuthSubject(
                501L, "t2_u", "T2", 1002L, 10L, Set.of(10L), List.of("USER"), List.of(), DataScopeLevel.SELF_ONLY, "WEB");

        try (MockedStatic<AuthContextHelper> authMock = mockStatic(AuthContextHelper.class)) {
            authMock.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(suspendedUser));

            // 1. Business API blocked with 403 T0102
            MockHttpServletRequest bizReq = new MockHttpServletRequest("GET", "/api/v1/system/users");
            MockHttpServletResponse bizRes = new MockHttpServletResponse();
            AtomicBoolean bizPassed = new AtomicBoolean(false);
            filter.doFilter(bizReq, bizRes, (r, s) -> bizPassed.set(true));
            assertThat(bizPassed.get()).isFalse();
            assertThat(bizRes.getStatus()).isEqualTo(403);
            assertThat(bizRes.getContentAsString()).contains("T0102");

            // 2. /api/v1/tenants/** skipped so platform admin can re-enable
            MockHttpServletRequest adminReq = new MockHttpServletRequest("PUT", "/api/v1/tenants/1002");
            MockHttpServletResponse adminRes = new MockHttpServletResponse();
            AtomicBoolean adminPassed = new AtomicBoolean(false);
            filter.doFilter(adminReq, adminRes, (r, s) -> adminPassed.set(true));
            assertThat(adminPassed.get()).isTrue();

            // 3. /api/v1/public/tenants/options skipped
            MockHttpServletRequest pubReq = new MockHttpServletRequest("GET", "/api/v1/public/tenants/options");
            MockHttpServletResponse pubRes = new MockHttpServletResponse();
            AtomicBoolean pubPassed = new AtomicBoolean(false);
            filter.doFilter(pubReq, pubRes, (r, s) -> pubPassed.set(true));
            assertThat(pubPassed.get()).isTrue();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("TenantPackageService syncs bound tenants on permission update and blocks deleting bound package")
    void packageUpdateSyncsBoundTenantsAndDeleteIsGuarded() {
        TenantPackageMapper packageMapper = mock(TenantPackageMapper.class);
        TenantAccountMapper accountMapper = mock(TenantAccountMapper.class);
        TenantLifecycleSeam.TenantBootstrapCallback callback = mock(TenantLifecycleSeam.TenantBootstrapCallback.class);
        ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> cbProvider = mock(ObjectProvider.class);
        when(cbProvider.getIfAvailable()).thenReturn(callback);

        TenantPackageEntity existing = new TenantPackageEntity();
        existing.setId(1021L);
        existing.setPackageCode("STANDARD_AI");
        existing.setPackageName("标准套餐");
        existing.setPermissionIdsJson("[300,301,302]");
        existing.setMaxUsersDefault(100);
        existing.setStatus("ACTIVE");
        when(packageMapper.selectById(1021L)).thenReturn(existing);
        when(packageMapper.updateById(any(TenantPackageEntity.class))).thenReturn(1);

        TenantAccountEntity boundTenant = new TenantAccountEntity();
        boundTenant.setId(1001L);
        boundTenant.setPackageId(1021L);
        when(accountMapper.selectList(any())).thenReturn(List.of(boundTenant));

        TenantPackageService service = new TenantPackageService(packageMapper, accountMapper, cbProvider, null);
        var updated = service.updatePackage(1021L, new TenantPackageService.SavePackageCommand(
                "STANDARD_AI", "标准套餐V2", List.of(300L, 301L), 120, "ACTIVE", "更新"));
        assertThat(updated.permissionIds()).containsExactly(300L, 301L);
        verify(callback).syncTenantPackagePermissions(1001L, List.of(300L, 301L));

        when(accountMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.deletePackage(1021L))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.RESOURCE_CONFLICT);
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("TenantAccountService auto-bootstraps new tenant inside TenantContext and exposes clean public options")
    void createTenantBootstrapsAdminAndListsPublicOptions() {
        TenantAccountMapper accountMapper = mock(TenantAccountMapper.class);
        TenantPackageMapper packageMapper = mock(TenantPackageMapper.class);
        TenantLifecycleSeam.TenantBootstrapCallback callback = mock(TenantLifecycleSeam.TenantBootstrapCallback.class);
        ObjectProvider<TenantLifecycleSeam.TenantBootstrapCallback> cbProvider = mock(ObjectProvider.class);
        when(cbProvider.getIfAvailable()).thenReturn(callback);

        when(accountMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            TenantAccountEntity entity = inv.getArgument(0);
            entity.setId(2005L);
            return 1;
        }).when(accountMapper).insert(any(TenantAccountEntity.class));

        TenantPackageEntity pkg = new TenantPackageEntity();
        pkg.setId(1021L);
        pkg.setPackageCode("STANDARD_AI");
        pkg.setPackageName("标准套餐");
        pkg.setPermissionIdsJson("[300,301]");
        pkg.setMaxUsersDefault(80);
        when(packageMapper.selectById(1021L)).thenReturn(pkg);

        AtomicLong observedTenantId = new AtomicLong(-1L);
        when(callback.provisionTenantAdmin(any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            observedTenantId.set(TenantContext.getTenantId());
            return new TenantLifecycleSeam.BootstrapResult(901L, 902L, 903L, "nova_admin", "Tenant@2026!");
        });

        TenantPackageService pkgService = new TenantPackageService(packageMapper, accountMapper, cbProvider, null);
        TenantAccountService accountService = new TenantAccountService(accountMapper, pkgService, cbProvider);

        TenantAccountService.TenantSummary created = accountService.createTenant(
                new TenantAccountService.SaveTenantCommand(
                        "NOVA", "新星科技", "王总", "13800138000", "ACTIVE", "PRO",
                        1021L, null, null, "nova_admin", "Nova@2026!"));

        assertThat(created.id()).isEqualTo(2005L);
        assertThat(created.maxUsers()).isEqualTo(80);
        assertThat(created.packageId()).isEqualTo(1021L);
        assertThat(created.bootstrapAdmin()).isNotNull();
        assertThat(created.bootstrapAdmin().adminUsername()).isEqualTo("nova_admin");
        assertThat(observedTenantId.get()).isEqualTo(2005L);

        // Public options exclude expired tenants and expose zero contact fields
        TenantAccountEntity valid = new TenantAccountEntity();
        valid.setId(1001L);
        valid.setTenantCode("ACME");
        valid.setTenantName("星火科技");
        valid.setStatus("ACTIVE");
        valid.setContactPhone("13999999999");

        TenantAccountEntity expired = new TenantAccountEntity();
        expired.setId(1009L);
        expired.setTenantCode("OLD");
        expired.setTenantName("过期租户");
        expired.setStatus("ACTIVE");
        expired.setExpireAt(LocalDateTime.now().minusDays(1));

        when(accountMapper.selectList(any())).thenReturn(List.of(valid, expired));
        List<TenantAccountService.PublicTenantOption> options = accountService.listPublicTenantOptions();
        assertThat(options).hasSize(1);
        assertThat(options.get(0).tenantCode()).isEqualTo("ACME");

        // @Sensitive(PHONE, bypassRoles={"SUPER_ADMIN"}) masks contactPhone for non-admin viewers
        tools.jackson.databind.json.JsonMapper jsonMapper = tools.jackson.databind.json.JsonMapper.builder().build();
        String nonAdminJson = SensitiveMaskingContext.executeWithRoles(
                Set.of("DEPT_MANAGER"), () -> jsonMapper.writeValueAsString(created));
        assertThat(jsonMapper.readTree(nonAdminJson).path("contactPhone").asString()).isEqualTo("138****8000");

        String superAdminJson = SensitiveMaskingContext.executeWithRoles(
                Set.of("SUPER_ADMIN"), () -> jsonMapper.writeValueAsString(created));
        assertThat(jsonMapper.readTree(superAdminJson).path("contactPhone").asString()).isEqualTo("13800138000");
    }

    @Test
    @DisplayName("TenantAccountService & TenantPackageService reject non-zero tenant callers and preserve masked phone & expireAt")
    void platformTenantGuardsAndMaskedUpdateGuardsWork() {
        TenantAccountMapper accountMapper = mock(TenantAccountMapper.class);
        TenantPackageMapper packageMapper = mock(TenantPackageMapper.class);
        TenantPackageService pkgService = new TenantPackageService(packageMapper, accountMapper, null, null);
        TenantAccountService accountService = new TenantAccountService(accountMapper, pkgService, null);

        AuthSubject subTenantAdmin = new AuthSubject(
                601L, "acme_admin", "星火管理员", 1001L, 10L, Set.of(10L),
                List.of("TENANT_ADMIN"), List.of("tenant:manage:read", "tenant:manage:write"),
                DataScopeLevel.ALL, "WEB");

        try (MockedStatic<AuthContextHelper> authMock = mockStatic(AuthContextHelper.class)) {
            authMock.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(subTenantAdmin));

            assertThatThrownBy(() -> accountService.pageTenants(new com.bootfather.core.framework.api.PageQuery(), null))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
            assertThatThrownBy(() -> pkgService.listPackages(null, null))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
            assertThatThrownBy(() -> accountService.deleteTenant(1002L))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
            assertThatThrownBy(() -> pkgService.deletePackage(1021L))
                    .isInstanceOf(BootFatherException.class)
                    .extracting(e -> ((BootFatherException) e).getErrorCode())
                    .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN);
        }

        // Platform admin updating tenant with masked contactPhone and null expireAt preserves original DB values
        LocalDateTime originalExpireAt = LocalDateTime.of(2028, 12, 31, 23, 59);
        TenantAccountEntity existing = new TenantAccountEntity();
        existing.setId(1001L);
        existing.setTenantCode("ACME");
        existing.setTenantName("星火科技");
        existing.setContactPhone("13912345678");
        existing.setStatus("ACTIVE");
        existing.setExpireAt(originalExpireAt);
        when(accountMapper.selectById(1001L)).thenReturn(existing);
        when(accountMapper.updateById(any(TenantAccountEntity.class))).thenReturn(1);

        AuthSubject platformAdmin = new AuthSubject(
                400L, "admin", "超管", 0L, 100L, Set.of(100L),
                List.of("SUPER_ADMIN"), List.of("tenant:manage:write"), DataScopeLevel.ALL, "WEB");
        try (MockedStatic<AuthContextHelper> authMock = mockStatic(AuthContextHelper.class)) {
            authMock.when(AuthContextHelper::currentSubject).thenReturn(Optional.of(platformAdmin));

            TenantAccountService.TenantSummary updated = accountService.updateTenant(1001L,
                    new TenantAccountService.SaveTenantCommand(
                            "ACME", "星火科技V2", "李总", "139****5678",
                            "ACTIVE", "PRO", null, 100, null, null, null));
            assertThat(updated.contactPhone()).isEqualTo("13912345678");
            assertThat(updated.expireAt()).isEqualTo(originalExpireAt);
        }
    }

    @Test
    @DisplayName("v1.2.7 hardening: TenantResolutionFilter fails closed with 401 when token is logged in but AuthSubject is missing")
    void tenantResolutionFilterFailsClosedOnSubjectlessAuthenticatedToken() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantResolutionFilter filter = new TenantResolutionFilter(props, new ObjectMapper(), null);

        MockHttpServletRequest apiReq = new MockHttpServletRequest("GET", "/api/v1/infra/params");
        apiReq.addHeader("X-Tenant-Id", "1002");
        MockHttpServletResponse apiResp = new MockHttpServletResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);

        try (MockedStatic<AuthContextHelper> authMock = mockStatic(AuthContextHelper.class)) {
            authMock.when(AuthContextHelper::currentSubject).thenReturn(Optional.empty());
            authMock.when(AuthContextHelper::isLoggedIn).thenReturn(true);

            filter.doFilter(apiReq, apiResp, (req, res) -> chainCalled.set(true));
            assertThat(chainCalled.get()).isFalse();
            assertThat(apiResp.getStatus()).isEqualTo(401);
            assertThat(apiResp.getContentAsString()).contains("A0100");

            // Login/logout/public endpoints remain reachable so the user can cleanly sign out or re-authenticate
            MockHttpServletRequest logoutReq = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
            MockHttpServletResponse logoutResp = new MockHttpServletResponse();
            AtomicBoolean logoutCalled = new AtomicBoolean(false);
            filter.doFilter(logoutReq, logoutResp, (req, res) -> logoutCalled.set(true));
            assertThat(logoutCalled.get()).isTrue();
            assertThat(logoutResp.getStatus()).isEqualTo(200);
        }
    }
}
