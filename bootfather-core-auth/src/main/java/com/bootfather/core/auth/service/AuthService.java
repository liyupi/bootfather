package com.bootfather.core.auth.service;

import cn.dev33.satoken.stp.StpUtil;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.LoginAttemptGuard;
import com.bootfather.core.auth.security.LoginCaptchaService;
import com.bootfather.core.auth.security.PasswordPolicyValidator;
import com.bootfather.core.auth.security.UserAgentParser;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 多端认证、会话管理与登录审计核心服务。
 */
public class AuthService {

    private static final long DEFAULT_RENEW_TIMEOUT_SECONDS = 86_400L;

    private final ObjectProvider<IdentityDirectorySeam> directoryProvider;
    private final LoginAttemptGuard loginAttemptGuard;
    private final PasswordPolicyValidator passwordPolicyValidator;
    private final LoginCaptchaService captchaService;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;

    public AuthService(ObjectProvider<IdentityDirectorySeam> directoryProvider,
                       LoginAttemptGuard loginAttemptGuard) {
        this(directoryProvider, loginAttemptGuard, null, null, null);
    }

    public AuthService(ObjectProvider<IdentityDirectorySeam> directoryProvider,
                       LoginAttemptGuard loginAttemptGuard,
                       PasswordPolicyValidator passwordPolicyValidator,
                       LoginCaptchaService captchaService) {
        this(directoryProvider, loginAttemptGuard, passwordPolicyValidator, captchaService, null);
    }

    public AuthService(ObjectProvider<IdentityDirectorySeam> directoryProvider,
                       LoginAttemptGuard loginAttemptGuard,
                       PasswordPolicyValidator passwordPolicyValidator,
                       LoginCaptchaService captchaService,
                       ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this.directoryProvider = directoryProvider;
        this.loginAttemptGuard = loginAttemptGuard;
        this.passwordPolicyValidator = passwordPolicyValidator;
        this.captchaService = captchaService;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
    }

    /**
     * 校验凭据并签发 Sa-Token 多端会话。
     *
     * @param username   登录账号
     * @param password   明文口令
     * @param tenantId   租户 ID（为空默认 0L）
     * @param deviceType 登录终端类型（WEB / APP / MINIAPP）
     * @param clientIp   客户端 IP
     * @param userAgent  客户端 UA
     * @return 签发令牌与主体快照
     */
    public SignInResult signIn(String username,
                               String password,
                               Long tenantId,
                               String deviceType,
                               String clientIp,
                               String userAgent) {
        return signIn(username, password, tenantId, deviceType, clientIp, userAgent, null, null);
    }

    /**
     * 在目标租户上下文内生成图形算术验证码（兼容租户级独立开启 {@code security.captcha.enabled}）。
     *
     * @param tenantId 可选目标租户 ID（为空时遵循当前请求上下文租户）
     * @return 验证码挑战载荷
     */
    public LoginCaptchaService.CaptchaChallenge generateCaptcha(Long tenantId) {
        if (captchaService == null) {
            return new LoginCaptchaService.CaptchaChallenge(false, "", "", 0L);
        }
        long resolvedTenant = tenantId != null ? tenantId : resolveContextTenantId();
        return runInTenantContext(resolvedTenant, captchaService::generate);
    }

    /**
     * 校验图形验证码（若启用）及账号口令并签发 Sa-Token 多端会话。
     *
     * @param username    登录账号
     * @param password    明文口令
     * @param tenantId    租户 ID（为空时优先取当前请求上下文租户，否则默认 0L）
     * @param deviceType  登录终端类型（WEB / APP / MINIAPP）
     * @param clientIp    客户端 IP
     * @param userAgent   客户端 UA
     * @param captchaId   可选验证码 ID
     * @param captchaCode 可选验证码答案
     * @return 签发令牌与主体快照
     */
    public SignInResult signIn(String username,
                               String password,
                               Long tenantId,
                               String deviceType,
                               String clientIp,
                               String userAgent,
                               String captchaId,
                               String captchaCode) {
        IdentityDirectorySeam directory = requireDirectory();
        // 统一前置裁剪登录名，杜绝 MySQL utf8mb4_unicode_ci (PAD SPACE) 尾随空格绕过 5 次防暴力破解锁定
        String normalizedUsername = username == null ? "" : username.trim();
        long resolvedTenant = tenantId != null ? tenantId : resolveContextTenantId();
        if (resolvedTenant < 0L) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "无效的租户标识: " + resolvedTenant);
        }
        String resolvedDevice = (deviceType == null || deviceType.isBlank())
                ? "WEB" : deviceType.toUpperCase(Locale.ROOT);
        UserAgentParser.ParsedUserAgent parsedUa = UserAgentParser.parse(userAgent);

        // 1. 先解析并核验目标租户启用态与有效期，再在目标租户隔离窗口内执行验证码、账号与权限查询，
        // 防止通过仅在请求体传 tenantId 绕过目标租户独立的验证码开关或导致跨租户查库错位。
        return runInTenantContext(resolvedTenant, () -> {
            assertTenantActiveIfAvailable(resolvedTenant, normalizedUsername,
                    resolvedDevice, clientIp, userAgent, parsedUa, directory);

            if (captchaService != null) {
                captchaService.verifyOrThrow(captchaId, captchaCode);
            }

            loginAttemptGuard.assertNotLocked(resolvedTenant, normalizedUsername);

            var credentialOpt = directory.findUserByUsername(normalizedUsername, resolvedTenant);
            if (credentialOpt.isEmpty()) {
                loginAttemptGuard.recordFailure(resolvedTenant, normalizedUsername);
                directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                        resolvedTenant, normalizedUsername, resolvedDevice, clientIp, userAgent,
                        parsedUa.browser(), parsedUa.osName(), false, "账号不存在"));
                throw new BootFatherException(StandardErrorCode.AUTH_INVALID_CREDENTIALS);
            }

            IdentityDirectorySeam.UserCredential credential = credentialOpt.get();
            if (!credential.active()) {
                directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                        resolvedTenant, normalizedUsername, resolvedDevice, clientIp, userAgent,
                        parsedUa.browser(), parsedUa.osName(), false, "账号已被禁用"));
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "当前账号已被停用");
            }

            if (!SmCryptoToolkit.verifyPassword(password, credential.passwordHash())) {
                int failures = loginAttemptGuard.recordFailure(resolvedTenant, normalizedUsername);
                directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                        resolvedTenant, normalizedUsername, resolvedDevice, clientIp, userAgent,
                        parsedUa.browser(), parsedUa.osName(), false,
                        "口令校验失败（第 " + failures + " 次）"));
                throw new BootFatherException(StandardErrorCode.AUTH_INVALID_CREDENTIALS);
            }

            loginAttemptGuard.clearFailures(resolvedTenant, normalizedUsername);

            return issueSessionForCredential(credential, resolvedDevice, clientIp, userAgent,
                    parsedUa, directory, "登录成功");
        });
    }

    /**
     * 为已通过外部可信认证（如微信/企微/钉钉/OIDC 社交 SSO）的用户直接签发真实 Sa-Token 多端会话。
     *
     * @param userId     已绑定平台用户主键
     * @param deviceType 登录终端类型（WEB / APP / MINIAPP）
     * @param clientIp   客户端 IP
     * @param userAgent  客户端 UA
     * @return 签发令牌与主体快照
     */
    public SignInResult issueSessionForUserId(Long userId,
                                              String deviceType,
                                              String clientIp,
                                              String userAgent) {
        return issueSessionForUserId(userId, null, deviceType, clientIp, userAgent);
    }

    /**
     * 为已通过外部可信认证（如微信/企微/钉钉/OIDC 社交 SSO）的用户直接签发真实 Sa-Token 多端会话，
     * 并在提供 {@code expectedTenantId} 时强校验目标用户真实所属租户一致，阻断跨租户账号接管。
     *
     * @param userId           已绑定平台用户主键
     * @param expectedTenantId 可选预期租户 ID（非空时强校验与目标用户真实租户一致）
     * @param deviceType       登录终端类型（WEB / APP / MINIAPP）
     * @param clientIp         客户端 IP
     * @param userAgent        客户端 UA
     * @return 签发令牌与主体快照
     */
    public SignInResult issueSessionForUserId(Long userId,
                                              Long expectedTenantId,
                                              String deviceType,
                                              String clientIp,
                                              String userAgent) {
        if (userId == null) {
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED, "无效的认证用户标识");
        }
        IdentityDirectorySeam directory = requireDirectory();
        String resolvedDevice = (deviceType == null || deviceType.isBlank())
                ? "WEB" : deviceType.toUpperCase(Locale.ROOT);
        UserAgentParser.ParsedUserAgent parsedUa = UserAgentParser.parse(userAgent);

        IdentityDirectorySeam.UserCredential credential = runIgnoringTenant(() -> directory.findUserById(userId))
                .orElseThrow(() -> new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED, "目标用户不存在"));
        long userTenant = credential.tenantId() == null ? 0L : credential.tenantId();
        if (expectedTenantId != null && expectedTenantId != userTenant) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "禁止跨租户签发其他租户账号会话");
        }
        return runInTenantContext(userTenant, () -> {
            if (!credential.active()) {
                directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                        userTenant, credential.username(), resolvedDevice, clientIp, userAgent,
                        parsedUa.browser(), parsedUa.osName(), false, "SSO 登录被拒：账号已被停用"));
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "当前账号已被停用");
            }

            assertTenantActiveIfAvailable(userTenant, credential.username(),
                    resolvedDevice, clientIp, userAgent, parsedUa, directory);

            return issueSessionForCredential(credential, resolvedDevice, clientIp, userAgent,
                    parsedUa, directory, "SSO 登录成功");
        });
    }

    /**
     * 续期当前有效 Sa-Token 会话并刷新最新权限主体快照（供前端无感续签）。
     *
     * @return 续期后的令牌与最新主体快照
     */
    public SignInResult refreshSession() {
        AuthSubject refreshed = currentSubject();
        if (tenantLifecycleProvider != null) {
            tenantLifecycleProvider.ifAvailable(seam -> seam.assertTenantActive(refreshed.tenantId()));
        }
        long configuredTimeout = StpUtil.getStpLogic().getConfigOrGlobal().getTimeout();
        long renewSeconds = configuredTimeout > 0 ? configuredTimeout : DEFAULT_RENEW_TIMEOUT_SECONDS;
        StpUtil.renewTimeout(renewSeconds);
        return new SignInResult(StpUtil.getTokenValue(), StpUtil.getTokenTimeout(), refreshed);
    }

    /**
     * 刷新当前会话主体的角色、权限与数据范围快照。
     *
     * <p>为何先豁免租户过滤查找本人账号再切回本人所属租户装载权限：
     * 平台超级管理员（租户 {@code 0}）携带 {@code X-Tenant-Id} 切换检视子租户时，
     * 仍必须准确加载自身账号与权限快照而绝不返回 401；同时实时校验账号启用态，
     * 若已被管理员禁用或逻辑删除则立即注销当前会话并返回 401。</p>
     *
     * @return 最新认证主体
     */
    public AuthSubject currentSubject() {
        AuthSubject cached = AuthContextHelper.requireSubject();
        IdentityDirectorySeam directory = requireDirectory();
        Optional<IdentityDirectorySeam.UserCredential> credOpt = runIgnoringTenant(
                () -> directory.findUserById(cached.userId()));
        if (credOpt.isEmpty() || !credOpt.get().active()) {
            logoutSafely();
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED, "账号已禁用或不存在，请重新登录");
        }
        IdentityDirectorySeam.UserCredential credential = credOpt.get();
        long ownTenant = credential.tenantId() == null ? 0L : credential.tenantId();
        AuthSubject refreshed = runInTenantContext(ownTenant, () -> buildSubject(credential, cached.deviceType(), directory));
        AuthContextHelper.bindSubject(refreshed);
        return refreshed;
    }

    /**
     * 当前登录用户自助修改登录口令（校验原口令、执行等保强口令策略并留痕审计）。
     *
     * @param currentPassword 当前原口令
     * @param newPassword     新口令
     * @param clientIp        客户端 IP
     */
    public void changeOwnPassword(String currentPassword, String newPassword, String clientIp) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        IdentityDirectorySeam directory = requireDirectory();
        Optional<IdentityDirectorySeam.UserCredential> credOpt = runIgnoringTenant(
                () -> directory.findUserById(subject.userId()));
        if (credOpt.isEmpty() || !credOpt.get().active()) {
            logoutSafely();
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED, "账号已禁用或不存在，请重新登录");
        }
        IdentityDirectorySeam.UserCredential credential = credOpt.get();

        if (!SmCryptoToolkit.verifyPassword(currentPassword, credential.passwordHash())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "原密码校验不正确");
        }
        if (currentPassword.equals(newPassword)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "新密码不能与原密码相同");
        }
        if (passwordPolicyValidator != null) {
            passwordPolicyValidator.validateOrThrow(newPassword);
        }
        long ownTenant = credential.tenantId() == null ? 0L : credential.tenantId();
        runInTenantContext(ownTenant, () -> {
            directory.updatePasswordHash(subject.userId(), SmCryptoToolkit.hashPassword(newPassword));
            directory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                    ownTenant, subject.userId(), subject.username(),
                    "AUTH", "CHANGE_PASSWORD", "PUT", "/api/v1/auth/password",
                    clientIp, true, "用户自助修改登录口令"));
            return null;
        });
        // 改密后立即吊销该用户在其他终端/浏览器的历史活跃会话，防止泄露 Token 继续刷新续期
        String currentToken = StpUtil.getTokenValue();
        List<String> activeTokens = StpUtil.getTokenValueListByLoginId(subject.userId());
        if (activeTokens != null) {
            for (String token : activeTokens) {
                if (token != null && !token.equals(currentToken)) {
                    StpUtil.kickoutByTokenValue(token);
                }
            }
        }
    }

    /**
     * 当前登录用户更新个人显示姓名与电子邮箱，并立即刷新会话主体快照。
     *
     * <p>若提交的邮箱为空或包含脱敏掩码星号 {@code *}，则自动保留数据库原值，防止前端误将脱敏串回写污染库表。</p>
     *
     * @param displayName 新显示姓名
     * @param email       新电子邮箱
     * @param clientIp    客户端 IP
     * @return 刷新后的认证主体
     */
    public AuthSubject updateOwnProfile(String displayName, String email, String clientIp) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        IdentityDirectorySeam directory = requireDirectory();
        Optional<IdentityDirectorySeam.UserCredential> credOpt = runIgnoringTenant(
                () -> directory.findUserById(subject.userId()));
        if (credOpt.isEmpty() || !credOpt.get().active()) {
            logoutSafely();
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED, "账号已禁用或不存在，请重新登录");
        }
        IdentityDirectorySeam.UserCredential credential = credOpt.get();
        String existingEmail = credential.email() == null ? "" : credential.email();
        String resolvedEmail = (email == null || email.contains("*")) ? existingEmail : email.trim();

        long ownTenant = credential.tenantId() == null ? 0L : credential.tenantId();
        runInTenantContext(ownTenant, () -> {
            directory.updateOwnProfile(subject.userId(), displayName.trim(), resolvedEmail);
            directory.recordOperationAudit(new IdentityDirectorySeam.OperationAuditEvent(
                    ownTenant, subject.userId(), subject.username(),
                    "AUTH", "UPDATE_PROFILE", "PUT", "/api/v1/auth/profile",
                    clientIp, true, "更新个人基础资料"));
            return null;
        });
        return currentSubject();
    }

    /**
     * 退出当前会话并记录审计事件。
     *
     * @param clientIp 客户端 IP
     */
    public void signOut(String clientIp) {
        AuthContextHelper.currentSubject().ifPresent(subject ->
                directoryProvider.ifAvailable(dir -> dir.recordOperationAudit(
                        new IdentityDirectorySeam.OperationAuditEvent(
                                subject.tenantId(), subject.userId(), subject.username(),
                                "AUTH", "LOGOUT", "POST", "/api/v1/auth/logout", clientIp, true, "主动退出登录"))));
        StpUtil.logout();
    }

    /**
     * 强制下线目标用户的全部在线终端会话（非平台超管仅允许踢出本租户内用户）。
     *
     * @param targetUserId 目标用户 ID
     * @param clientIp     操作人 IP
     */
    public void kickoutUser(Long targetUserId, String clientIp) {
        AuthSubject operator = AuthContextHelper.requireSubject();
        if (!isPlatformSuperAdmin(operator)) {
            IdentityDirectorySeam directory = requireDirectory();
            var target = directory.findUserById(targetUserId)
                    .orElseThrow(() -> new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND,
                            "目标用户不存在: " + targetUserId));
            if (!Objects.equals(target.tenantId(), operator.tenantId())) {
                throw new BootFatherException(StandardErrorCode.TENANT_ISOLATION_VIOLATION,
                        "禁止跨租户强制下线其他租户用户会话");
            }
            List<String> targetRoles = directory.loadRoleCodes(targetUserId);
            if (targetRoles != null && targetRoles.stream()
                    .anyMatch(r -> r != null && "SUPER_ADMIN".equalsIgnoreCase(r.trim()))) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止非平台超级管理员强制下线 SUPER_ADMIN 会话");
            }
            List<String> targetPerms = directory.loadPermissionCodes(targetUserId);
            java.util.Set<String> operatorPerms = operator.permissions() == null
                    ? java.util.Set.of() : java.util.Set.copyOf(operator.permissions());
            if (targetPerms != null && targetPerms.stream()
                    .anyMatch(p -> p != null && !p.isBlank() && !operatorPerms.contains(p))) {
                throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                        "禁止强制下线权限范围高于当前操作人的账号会话");
            }
        }
        StpUtil.kickout(targetUserId);
        directoryProvider.ifAvailable(dir -> dir.recordOperationAudit(
                new IdentityDirectorySeam.OperationAuditEvent(
                        operator.tenantId(), operator.userId(), operator.username(),
                        "AUTH", "KICK_SESSION", "POST", "/api/v1/auth/sessions/" + targetUserId + "/kick",
                        clientIp, true, "强制下线用户ID=" + targetUserId)));
    }

    /**
     * 查询当前活跃在线会话列表摘要（强制多租户隔离：仅平台租户 0 的 SUPER_ADMIN 可跨租户查看）。
     *
     * @return 在线用户会话摘要
     */
    public List<OnlineSessionSummary> listOnlineSessions() {
        AuthSubject caller = AuthContextHelper.requireSubject();
        boolean platformSuperAdmin = isPlatformSuperAdmin(caller);
        Long callerTenantId = caller.tenantId() == null ? 0L : caller.tenantId();

        List<String> sessionIds = StpUtil.searchSessionId("", 0, -1, false);
        return sessionIds.stream()
                .map(sid -> {
                    var session = StpUtil.getSessionBySessionId(sid);
                    if (session == null) {
                        return null;
                    }
                    Object raw = session.get(AuthContextHelper.SESSION_SUBJECT_KEY);
                    if (raw instanceof AuthSubject subject) {
                        Long sessionTenantId = subject.tenantId() == null ? 0L : subject.tenantId();
                        if (!platformSuperAdmin && !Objects.equals(callerTenantId, sessionTenantId)) {
                            return null;
                        }
                        return new OnlineSessionSummary(
                                subject.userId(),
                                subject.username(),
                                subject.displayName(),
                                subject.tenantId(),
                                subject.deviceType(),
                                session.getCreateTime()
                        );
                    }
                    return null;
                })
                .filter(item -> item != null)
                .limit(100)
                .toList();
    }

    private SignInResult issueSessionForCredential(IdentityDirectorySeam.UserCredential credential,
                                                   String resolvedDevice,
                                                   String clientIp,
                                                   String userAgent,
                                                   UserAgentParser.ParsedUserAgent parsedUa,
                                                   IdentityDirectorySeam directory,
                                                   String auditMessage) {
        AuthSubject subject = buildSubject(credential, resolvedDevice, directory);
        StpUtil.login(credential.userId(), resolvedDevice);
        AuthContextHelper.bindSubject(subject);

        directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                credential.tenantId(), credential.username(), resolvedDevice, clientIp, userAgent,
                parsedUa.browser(), parsedUa.osName(), true, auditMessage));

        return new SignInResult(StpUtil.getTokenValue(), StpUtil.getTokenTimeout(), subject);
    }

    private AuthSubject buildSubject(IdentityDirectorySeam.UserCredential credential,
                                     String deviceType,
                                     IdentityDirectorySeam directory) {
        List<String> roles = directory.loadRoleCodes(credential.userId());
        List<String> permissions = directory.loadPermissionCodes(credential.userId());
        DataScopeLevel dataScope = directory.resolveDataScope(credential.userId());
        Set<Long> accessibleDepts = directory.resolveAccessibleDepartmentIds(
                credential.userId(), credential.departmentId(), dataScope);

        return new AuthSubject(
                credential.userId(),
                credential.username(),
                credential.displayName(),
                credential.tenantId(),
                credential.departmentId(),
                accessibleDepts,
                roles,
                permissions,
                dataScope,
                deviceType,
                credential.email() == null ? "" : credential.email()
        );
    }

    private long resolveContextTenantId() {
        if (tenantLifecycleProvider == null) {
            return 0L;
        }
        TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
        if (seam == null) {
            return 0L;
        }
        Optional<Long> explicit = seam.currentExplicitTenantId();
        return (explicit != null && explicit.isPresent()) ? explicit.get() : 0L;
    }

    private <T> T runInTenantContext(Long tenantId, Supplier<T> action) {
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

    private void logoutSafely() {
        try {
            StpUtil.logout();
        } catch (Exception ignored) {
            // 非 Web 单元测试环境下忽略 Sa-Token 上下文注销异常
        }
    }

    private void assertTenantActiveIfAvailable(Long tenantId,
                                               String username,
                                               String deviceType,
                                               String clientIp,
                                               String userAgent,
                                               UserAgentParser.ParsedUserAgent parsedUa,
                                               IdentityDirectorySeam directory) {
        if (tenantLifecycleProvider == null) {
            return;
        }
        TenantLifecycleSeam seam = tenantLifecycleProvider.getIfAvailable();
        if (seam == null) {
            return;
        }
        try {
            seam.assertTenantActive(tenantId == null ? 0L : tenantId);
        } catch (BootFatherException ex) {
            directory.recordLoginAttempt(new IdentityDirectorySeam.LoginAuditEvent(
                    tenantId == null ? 0L : tenantId, username, deviceType, clientIp, userAgent,
                    parsedUa.browser(), parsedUa.osName(), false, ex.getMessage()));
            throw ex;
        }
    }

    private boolean isPlatformSuperAdmin(AuthSubject subject) {
        return subject != null && subject.isPlatformSuperAdmin();
    }

    private IdentityDirectorySeam requireDirectory() {
        IdentityDirectorySeam directory = directoryProvider.getIfAvailable();
        if (directory == null) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "未检测到 IdentityDirectorySeam 实现，请确认已启用 bootfather-core-system 模块");
        }
        return directory;
    }

    /**
     * 登录成功结果载荷。
     */
    public record SignInResult(String accessToken, long expiresInSeconds, AuthSubject subject) {
    }

    /**
     * 在线会话摘要。
     */
    public record OnlineSessionSummary(
            Long userId,
            String username,
            String displayName,
            Long tenantId,
            String deviceType,
            long sessionCreatedAtEpochMs
    ) {
    }
}
