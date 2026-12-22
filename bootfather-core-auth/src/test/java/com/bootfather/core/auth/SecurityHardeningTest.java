package com.bootfather.core.auth;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.LoginAttemptGuard;
import com.bootfather.core.auth.security.LoginCaptchaService;
import com.bootfather.core.auth.security.PasswordPolicyValidator;
import com.bootfather.core.auth.security.PathNormalizationSecurityFilter;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.auth.security.Sm4KeySecurityGuard;
import com.bootfather.core.auth.security.UserAgentParser;
import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 等保安全基线与 URL 路径鉴权绕过防护单元测试（验证 CVE-2026-82533 类路径绕过拦截、Origin 校验与暴力登录锁定）。
 */
class SecurityHardeningTest {

    @Test
    @DisplayName("PathNormalizationSecurityFilter blocks matrix params, traversal, double slash, and encoded bypasses")
    void pathFilterBlocksBypassVectors() throws Exception {
        SecurityBaselineProperties props = new SecurityBaselineProperties();
        PathNormalizationSecurityFilter filter = new PathNormalizationSecurityFilter(props, new ObjectMapper());

        String[] maliciousPaths = {
                "/api/v1/public/meta/../../system/users",
                "/api/v1/system/users;jsessionid=evil",
                "/api/v1//system/users",
                "/api/v1/system/%2e%2e/users",
                "/api/v1/system%2fusers",
                "/api/v1/system\\users"
        };

        for (String path : maliciousPaths) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse res = new MockHttpServletResponse();
            AtomicBoolean passed = new AtomicBoolean(false);
            FilterChain chain = (r, s) -> passed.set(true);

            filter.doFilter(req, res, chain);
            assertThat(passed.get()).as("Malicious path should be blocked: " + path).isFalse();
            assertThat(res.getStatus()).isEqualTo(403);
            assertThat(res.getHeader("X-Frame-Options")).isEqualTo("DENY");
            assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        }
    }

    @Test
    @DisplayName("PathNormalizationSecurityFilter rejects unauthorized cross-site Origin on state-changing POST")
    void pathFilterBlocksUnauthorizedOrigin() throws Exception {
        SecurityBaselineProperties props = new SecurityBaselineProperties();
        PathNormalizationSecurityFilter filter = new PathNormalizationSecurityFilter(props, new ObjectMapper());

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/system/users");
        req.addHeader("Origin", "https://evil-attacker.example");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);

        filter.doFilter(req, res, (r, s) -> passed.set(true));
        assertThat(passed.get()).isFalse();
        assertThat(res.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("PasswordPolicyValidator enforces length, complexity, and weak-password denylist")
    void passwordPolicyEnforcesComplexity() {
        PasswordPolicyValidator validator = new PasswordPolicyValidator(new SecurityBaselineProperties());
        validator.validateOrThrow("BootFather@2026!");

        assertThatThrownBy(() -> validator.validateOrThrow("123456"))
                .isInstanceOf(BootFatherException.class)
                .extracting(ex -> ((BootFatherException) ex).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_WEAK_PASSWORD);

        assertThatThrownBy(() -> validator.validateOrThrow("alllowercase123"))
                .isInstanceOf(BootFatherException.class)
                .extracting(ex -> ((BootFatherException) ex).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_WEAK_PASSWORD);
    }

    @Test
    @DisplayName("LoginAttemptGuard locks account after reaching max consecutive failures")
    void loginAttemptGuardLocksOnThreshold() {
        SecurityBaselineProperties props = new SecurityBaselineProperties();
        props.setMaxLoginFailures(3);
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-auth-test", 100, Duration.ofMinutes(5));
        LoginAttemptGuard guard = new LoginAttemptGuard(cache, props);

        guard.assertNotLocked(0L, "alice");
        guard.recordFailure(0L, "alice");
        guard.recordFailure(0L, "alice");
        guard.assertNotLocked(0L, "alice");
        guard.recordFailure(0L, "alice");

        assertThatThrownBy(() -> guard.assertNotLocked(0L, "alice"))
                .isInstanceOf(BootFatherException.class)
                .extracting(ex -> ((BootFatherException) ex).getErrorCode())
                .isEqualTo(StandardErrorCode.AUTH_ACCOUNT_LOCKED);

        guard.clearFailures(0L, "alice");
        guard.assertNotLocked(0L, "alice");
    }

    @Test
    @DisplayName("UserAgentParser accurately extracts browser and OS across desktop and mobile agents")
    void userAgentParserExtractsBrowserAndOs() {
        var chromeMac = UserAgentParser.parse(
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36");
        assertThat(chromeMac.browser()).isEqualTo("Chrome");
        assertThat(chromeMac.osName()).isEqualTo("macOS");

        var edgeWin = UserAgentParser.parse(
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0 Safari/537.36 Edg/134.0");
        assertThat(edgeWin.browser()).isEqualTo("Edge");
        assertThat(edgeWin.osName()).isEqualTo("Windows 10/11");

        var safariIos = UserAgentParser.parse(
                "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Safari/604.1");
        assertThat(safariIos.browser()).isEqualTo("Safari");
        assertThat(safariIos.osName()).isEqualTo("iOS");

        var unknown = UserAgentParser.parse(null);
        assertThat(unknown.browser()).isEqualTo("Unknown");
        assertThat(unknown.osName()).isEqualTo("Unknown");
    }

    @Test
    @DisplayName("Sm4KeySecurityGuard warns in dev and fails fast in prod when default SM4 key is unchanged")
    void sm4KeySecurityGuardFailsFastInProd() {
        SecurityBaselineProperties props = new SecurityBaselineProperties();
        MockEnvironment devEnv = new MockEnvironment().withProperty("test", "1");
        devEnv.setActiveProfiles("mysql");
        new Sm4KeySecurityGuard(props, devEnv).validateKey();

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        Sm4KeySecurityGuard prodGuard = new Sm4KeySecurityGuard(props, prodEnv);
        assertThatThrownBy(prodGuard::validateKey)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("default development SM4 key");

        props.setFieldSm4Key("fedcba9876543210fedcba9876543210");
        prodGuard.validateKey();
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("AuthService isolates online sessions per tenant and blocks login for suspended tenants")
    void authServiceEnforcesSessionTenantIsolationAndTenantActiveCheck() {
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(dirProvider.getIfAvailable()).thenReturn(directory);

        TenantLifecycleSeam lifecycle = mock(TenantLifecycleSeam.class);
        ObjectProvider<TenantLifecycleSeam> lifecycleProvider = mock(ObjectProvider.class);
        when(lifecycleProvider.getIfAvailable()).thenReturn(lifecycle);

        SecurityBaselineProperties props = new SecurityBaselineProperties();
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-auth-iso", 100, Duration.ofMinutes(5));
        AuthService authService = new AuthService(
                dirProvider, new LoginAttemptGuard(cache, props), null, null, lifecycleProvider);

        // 1. Suspended tenant blocked before session issuance
        String hash = com.bootfather.core.auth.crypto.SmCryptoToolkit.hashPassword("Acme@2026!");
        when(directory.findUserByUsername("alice", 1001L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(501L, "alice", hash, "Alice", 1001L, 10L, true)));
        doThrow(new BootFatherException(StandardErrorCode.TENANT_SUSPENDED, "租户已停用"))
                .when(lifecycle).assertTenantActive(1001L);

        assertThatThrownBy(() -> authService.signIn("alice", "Acme@2026!", 1001L, "WEB", "127.0.0.1", "curl/8.0"))
                .isInstanceOf(BootFatherException.class)
                .extracting(ex -> ((BootFatherException) ex).getErrorCode())
                .isEqualTo(StandardErrorCode.TENANT_SUSPENDED);

        // 2. Non-zero tenant admin only sees sessions within their own tenant
        AuthSubject tenant1001Admin = new AuthSubject(
                501L, "t1_admin", "T1 Admin", 1001L, 10L, Set.of(10L),
                List.of("TENANT_ADMIN"), List.of("iam:session:view"), DataScopeLevel.ALL, "WEB");
        AuthSubject tenant1002User = new AuthSubject(
                601L, "t2_user", "T2 User", 1002L, 20L, Set.of(20L),
                List.of("STAFF_MEMBER"), List.of(), DataScopeLevel.SELF_ONLY, "WEB");
        AuthSubject platformSuperAdmin = new AuthSubject(
                400L, "admin", "Platform Admin", 0L, 100L, Set.of(100L),
                List.of("SUPER_ADMIN"), List.of("iam:session:view"), DataScopeLevel.ALL, "WEB");

        SaSession s1 = mock(SaSession.class);
        when(s1.get(AuthContextHelper.SESSION_SUBJECT_KEY)).thenReturn(tenant1001Admin);
        when(s1.getCreateTime()).thenReturn(1000L);
        SaSession s2 = mock(SaSession.class);
        when(s2.get(AuthContextHelper.SESSION_SUBJECT_KEY)).thenReturn(tenant1002User);
        when(s2.getCreateTime()).thenReturn(2000L);

        try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class);
             MockedStatic<AuthContextHelper> ctxMock = mockStatic(AuthContextHelper.class)) {
            stpMock.when(() -> StpUtil.searchSessionId("", 0, -1, false)).thenReturn(List.of("sid-1", "sid-2"));
            stpMock.when(() -> StpUtil.getSessionBySessionId("sid-1")).thenReturn(s1);
            stpMock.when(() -> StpUtil.getSessionBySessionId("sid-2")).thenReturn(s2);

            ctxMock.when(AuthContextHelper::requireSubject).thenReturn(tenant1001Admin);
            List<AuthService.OnlineSessionSummary> t1Sessions = authService.listOnlineSessions();
            assertThat(t1Sessions).hasSize(1);
            assertThat(t1Sessions.get(0).tenantId()).isEqualTo(1001L);

            ctxMock.when(AuthContextHelper::requireSubject).thenReturn(platformSuperAdmin);
            List<AuthService.OnlineSessionSummary> allSessions = authService.listOnlineSessions();
            assertThat(allSessions).hasSize(2);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("Disabled user is rejected in currentSubject/refreshSession with 401 and StpUtil.logout()")
    void disabledUserRejectedInCurrentSubjectAndRefreshSession() {
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(dirProvider.getIfAvailable()).thenReturn(directory);

        SecurityBaselineProperties props = new SecurityBaselineProperties();
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-auth-dis", 100, Duration.ofMinutes(5));
        AuthService authService = new AuthService(dirProvider, new LoginAttemptGuard(cache, props));

        AuthSubject cached = new AuthSubject(
                502L, "bob", "Bob", 0L, 101L, Set.of(101L),
                List.of("STAFF_MEMBER"), List.of(), DataScopeLevel.SELF_ONLY, "WEB", "bob@bootfather.com");

        // User was disabled in DB after token issuance
        when(directory.findUserById(502L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(
                        502L, "bob", "hash", "Bob", 0L, 101L, false, "bob@bootfather.com")));

        try (MockedStatic<StpUtil> stpMock = mockStatic(StpUtil.class);
             MockedStatic<AuthContextHelper> ctxMock = mockStatic(AuthContextHelper.class)) {
            ctxMock.when(AuthContextHelper::requireSubject).thenReturn(cached);

            assertThatThrownBy(authService::currentSubject)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_UNAUTHORIZED));
            stpMock.verify(StpUtil::logout);

            assertThatThrownBy(authService::refreshSession)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_UNAUTHORIZED));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("updateOwnProfile preserves existing email on masked '*' input and exposes unmasked own email in AuthSubject")
    void updateOwnProfilePreservesEmailOnMaskedInput() {
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(dirProvider.getIfAvailable()).thenReturn(directory);

        SecurityBaselineProperties props = new SecurityBaselineProperties();
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-auth-prof", 100, Duration.ofMinutes(5));
        AuthService authService = new AuthService(dirProvider, new LoginAttemptGuard(cache, props));

        AuthSubject cached = new AuthSubject(
                503L, "carol", "Carol", 0L, 101L, Set.of(101L),
                List.of("STAFF_MEMBER"), List.of(), DataScopeLevel.SELF_ONLY, "WEB", "carol@bootfather.com");

        when(directory.findUserById(503L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(
                        503L, "carol", "hash", "Carol Renamed", 0L, 101L, true, "carol@bootfather.com")));
        when(directory.loadRoleCodes(503L)).thenReturn(List.of("STAFF_MEMBER"));
        when(directory.loadPermissionCodes(503L)).thenReturn(List.of());
        when(directory.resolveDataScope(503L)).thenReturn(DataScopeLevel.SELF_ONLY);
        when(directory.resolveAccessibleDepartmentIds(503L, 101L, DataScopeLevel.SELF_ONLY)).thenReturn(Set.of(101L));

        try (MockedStatic<AuthContextHelper> ctxMock = mockStatic(AuthContextHelper.class)) {
            ctxMock.when(AuthContextHelper::requireSubject).thenReturn(cached);

            AuthSubject updated = authService.updateOwnProfile("Carol Renamed", "ca***@bootfather.com", "127.0.0.1");
            verify(directory).updateOwnProfile(503L, "Carol Renamed", "carol@bootfather.com");
            assertThat(updated.email()).isEqualTo("carol@bootfather.com");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("signIn verifies captcha inside targetTenantId execution window to prevent multi-tenant captcha bypass")
    void signInRunsCaptchaInsideTargetTenantContext() {
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(dirProvider.getIfAvailable()).thenReturn(directory);

        TenantLifecycleSeam lifecycle = mock(TenantLifecycleSeam.class);
        ObjectProvider<TenantLifecycleSeam> lifecycleProvider = mock(ObjectProvider.class);
        when(lifecycleProvider.getIfAvailable()).thenReturn(lifecycle);

        java.util.concurrent.atomic.AtomicLong activeTenant = new java.util.concurrent.atomic.AtomicLong(0L);
        doAnswer(inv -> {
            long previous = activeTenant.get();
            activeTenant.set(inv.getArgument(0));
            try {
                java.util.function.Supplier<?> action = inv.getArgument(1);
                return action.get();
            } finally {
                activeTenant.set(previous);
            }
        }).when(lifecycle).executeAsTenant(eq(1001L), any());

        LoginCaptchaService captchaService = mock(LoginCaptchaService.class);
        doAnswer(inv -> {
            if (activeTenant.get() == 1001L) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "请输入图形验证码");
            }
            return null;
        }).when(captchaService).verifyOrThrow(any(), any());

        SecurityBaselineProperties props = new SecurityBaselineProperties();
        MultiLevelCacheService cache = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-auth-cap-mt", 100, Duration.ofMinutes(5));
        AuthService authService = new AuthService(
                dirProvider, new LoginAttemptGuard(cache, props), null, captchaService, lifecycleProvider);

        assertThatThrownBy(() -> authService.signIn("alice", "Acme@2026!", 1001L, "WEB", "127.0.0.1", "curl", null, null))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("验证码");

        // AuthController ignores spoofed X-Forwarded-For by default (trustForwardHeaders=false)
        AuthService mockAuth = mock(AuthService.class);
        LoginCaptchaService mockCaptcha = mock(LoginCaptchaService.class);
        com.bootfather.core.auth.web.AuthController controller =
                new com.bootfather.core.auth.web.AuthController(mockAuth, mockCaptcha);
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        req.setRemoteAddr("10.20.30.40");
        req.addHeader("X-Forwarded-For", "1.2.3.4");
        controller.logout(req);
        verify(mockAuth).signOut("10.20.30.40");
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("RedissonSaTokenDao allows real SaSession with AuthSubject and rejects disallowed gadget classes")
    void redissonSaTokenDaoAllowsSaSessionAndRejectsDisallowedClasses() throws Exception {
        org.redisson.api.RedissonClient redisson = mock(org.redisson.api.RedissonClient.class);
        org.redisson.api.RBucket<byte[]> bucket = mock(org.redisson.api.RBucket.class);
        java.util.concurrent.atomic.AtomicReference<byte[]> store = new java.util.concurrent.atomic.AtomicReference<>();
        when(redisson.getBucket(org.mockito.ArgumentMatchers.anyString(),
                eq(org.redisson.client.codec.ByteArrayCodec.INSTANCE)))
                .thenReturn((org.redisson.api.RBucket) bucket);
        org.mockito.Mockito.doAnswer(inv -> {
            store.set(inv.getArgument(0));
            return null;
        }).when(bucket).set(any(byte[].class), any(Duration.class));
        when(bucket.get()).thenAnswer(inv -> store.get());

        com.bootfather.core.auth.satoken.RedissonSaTokenDao dao =
                new com.bootfather.core.auth.satoken.RedissonSaTokenDao(redisson);

        SaSession session = new SaSession("Authorization:login:session:400");
        AuthSubject subject = new AuthSubject(
                400L, "admin", "平台超管", 0L, 100L, Set.of(100L, 101L),
                List.of("SUPER_ADMIN"), List.of("iam:user:read"), DataScopeLevel.CUSTOM, "WEB", "admin@bootfather.com");
        session.set(AuthContextHelper.SESSION_SUBJECT_KEY, subject);
        session.addTerminal(new cn.dev33.satoken.session.SaTerminalInfo(1, "tok-123", "WEB", null));

        dao.setObject("Authorization:login:session:400", session, 3600L);
        Object restored = dao.getObject("Authorization:login:session:400");
        assertThat(restored).isInstanceOf(SaSession.class);
        SaSession restoredSession = (SaSession) restored;
        assertThat(restoredSession.get(AuthContextHelper.SESSION_SUBJECT_KEY)).isEqualTo(subject);

        // Disallowed class outside allowlist (java.io.File) must be rejected by ObjectInputFilter
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream oos = new java.io.ObjectOutputStream(baos)) {
            oos.writeObject(new java.io.File("/etc/passwd"));
        }
        store.set(baos.toByteArray());
        assertThat(dao.getObject("Authorization:login:session:evil")).isNull();
    }

    @Test
    @DisplayName("RedissonSaTokenDao.searchData honors SaFoxUtil sortType semantics across multi-page scans >500 keys")
    void redissonSaTokenDaoSearchDataPaginatesForwardAndReverseCorrectly() {
        org.redisson.api.RedissonClient redisson = mock(org.redisson.api.RedissonClient.class);
        org.redisson.api.RKeys rKeys = mock(org.redisson.api.RKeys.class);
        when(redisson.getKeys()).thenReturn(rKeys);

        List<String> allKeys = new java.util.ArrayList<>(1200);
        for (int i = 0; i < 1200; i++) {
            allKeys.add(String.format("Authorization:login:session:%04d", i));
        }
        when(rKeys.getKeys(any(org.redisson.api.options.KeysScanOptions.class))).thenReturn(allKeys);

        com.bootfather.core.auth.satoken.RedissonSaTokenDao dao =
                new com.bootfather.core.auth.satoken.RedissonSaTokenDao(redisson);

        // Forward pagination (sortType = true): must visit all 1200 unique sessions across 3 pages without skipping
        List<String> page1 = dao.searchData("Authorization:login:session:", "", 0, 500, true);
        List<String> page2 = dao.searchData("Authorization:login:session:", "", 500, 500, true);
        List<String> page3 = dao.searchData("Authorization:login:session:", "", 1000, 500, true);
        assertThat(page1).hasSize(500);
        assertThat(page2).hasSize(500);
        assertThat(page3).hasSize(200);
        Set<String> visited = new java.util.LinkedHashSet<>();
        visited.addAll(page1);
        visited.addAll(page2);
        visited.addAll(page3);
        assertThat(visited).hasSize(1200);
        assertThat(page1.get(0)).endsWith("0000");
        assertThat(page2.get(0)).endsWith("0500");
        assertThat(page3.get(199)).endsWith("1199");

        // Reverse pagination (sortType = false): must NOT early-stop before reversing, so page 1 starts at 1199
        List<String> revPage1 = dao.searchData("Authorization:login:session:", "", 0, 500, false);
        List<String> revPage2 = dao.searchData("Authorization:login:session:", "", 500, 500, false);
        assertThat(revPage1.get(0)).endsWith("1199");
        assertThat(revPage2.get(0)).endsWith("0699");

        // Sm4KeySecurityGuard must fail-fast on non-32-hex SM4 key format
        SecurityBaselineProperties badProps = new SecurityBaselineProperties();
        badProps.setFieldSm4Key("not-a-valid-32-hex-key");
        org.springframework.mock.env.MockEnvironment env = new org.springframework.mock.env.MockEnvironment();
        Sm4KeySecurityGuard guard = new Sm4KeySecurityGuard(badProps, env);
        assertThatThrownBy(guard::validateKey)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32-character hexadecimal");

        // Whitespace-padded SM4 key (e.g. K8s secret file trailing newline) must pass startup & runtime SM4 crypto
        SecurityBaselineProperties paddedProps = new SecurityBaselineProperties();
        paddedProps.setFieldSm4Key("  fedcba9876543210fedcba9876543210\n");
        new Sm4KeySecurityGuard(paddedProps, env).validateKey();
        String enc = com.bootfather.core.auth.crypto.SmCryptoToolkit.sm4EncryptCbc(
                "13800138000", paddedProps.getFieldSm4Key());
        assertThat(com.bootfather.core.auth.crypto.SmCryptoToolkit.sm4DecryptCbc(
                enc, "  fedcba9876543210fedcba9876543210\r\n")).isEqualTo("13800138000");

        // RedissonSaTokenDao.searchData must deduplicate duplicate SCAN keys and escape Redis glob chars
        List<String> dupScanKeys = List.of(
                "Authorization:login:session:1001",
                "Authorization:login:session:1001",
                "Authorization:login:session:1002",
                "Authorization:login:session:1002",
                "Authorization:login:session:1003"
        );
        org.mockito.ArgumentCaptor<org.redisson.api.options.KeysScanOptions> scanCaptor =
                org.mockito.ArgumentCaptor.forClass(org.redisson.api.options.KeysScanOptions.class);
        when(rKeys.getKeys(scanCaptor.capture())).thenReturn(dupScanKeys);
        List<String> dedupPage = dao.searchData("Authorization:login:session:", "a*b?[c]\\d", 0, 3, true);
        assertThat(dedupPage).containsExactly(
                "Authorization:login:session:1001",
                "Authorization:login:session:1002",
                "Authorization:login:session:1003");
        assertThat(((org.redisson.api.options.KeysScanParams) scanCaptor.getValue()).getPattern())
                .isEqualTo("Authorization:login:session:*a\\*b\\?\\[c\\]\\\\d*");
    }
}
