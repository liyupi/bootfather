package com.bootfather.core.auth.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.security.LoginCaptchaService;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.web.guard.RateLimit;
import com.bootfather.core.framework.web.guard.RepeatSubmit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 多端认证与在线会话管理接口。
 */
@Tag(name = "Authentication & Sessions", description = "Sa-Token 多端登录、主体查询与在线会话管理")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final LoginCaptchaService captchaService;
    private final boolean trustForwardHeaders;

    /**
     * Spring 自动装配构造器，从安全基线配置读取是否信任反向代理 {@code X-Forwarded-For}。
     *
     * @param authService                认证服务
     * @param captchaService             验证码服务
     * @param securityPropertiesProvider 安全基线配置提供器
     */
    @Autowired
    public AuthController(AuthService authService,
                          LoginCaptchaService captchaService,
                          ObjectProvider<SecurityBaselineProperties> securityPropertiesProvider) {
        this(authService, captchaService,
                securityPropertiesProvider != null
                        && securityPropertiesProvider.getIfAvailable() != null
                        && securityPropertiesProvider.getIfAvailable().isTrustForwardHeaders());
    }

    /**
     * 单元测试兼容构造器（默认不信任 {@code X-Forwarded-For} 请求头）。
     *
     * @param authService    认证服务
     * @param captchaService 验证码服务
     */
    public AuthController(AuthService authService, LoginCaptchaService captchaService) {
        this(authService, captchaService, false);
    }

    /**
     * 单元测试完整构造器，支持显式配置是否信任反向代理透传的 {@code X-Forwarded-For}。
     *
     * @param authService         认证服务
     * @param captchaService      验证码服务
     * @param trustForwardHeaders 是否信任 {@code X-Forwarded-For}
     */
    public AuthController(AuthService authService,
                          LoginCaptchaService captchaService,
                          boolean trustForwardHeaders) {
        this.authService = authService;
        this.captchaService = captchaService;
        this.trustForwardHeaders = trustForwardHeaders;
    }

    @Operation(summary = "获取登录图形算术验证码（未启用时返回 enabled=false）")
    @RateLimit(maxRequests = 120, windowSeconds = 60, keyScope = RateLimit.KeyScope.IP)
    @GetMapping("/captcha")
    public ApiResponse<LoginCaptchaService.CaptchaChallenge> captcha(
            @RequestParam(value = "tenantId", required = false) Long queryTenantId,
            @RequestHeader(value = "X-Tenant-Id", required = false) Long headerTenantId) {
        Long resolvedTenant = queryTenantId != null ? queryTenantId : headerTenantId;
        if (resolvedTenant != null) {
            return ApiResponse.ok(authService.generateCaptcha(resolvedTenant));
        }
        return ApiResponse.ok(captchaService.generate());
    }

    /**
     * 账号口令登录（显式白名单，受等保防暴力破解锁定保护）。
     *
     * @param command  登录入参
     * @param tenantId 可选租户请求头
     * @param request  HTTP 请求
     * @return 访问令牌与认证主体
     */
    @Operation(summary = "账号密码登录")
    @RateLimit(maxRequests = 120, windowSeconds = 60, keyScope = RateLimit.KeyScope.IP, message = "登录请求过于频繁，请稍后再试")
    @PostMapping("/login")
    public ApiResponse<AuthService.SignInResult> login(
            @Valid @RequestBody SignInCommand command,
            @RequestHeader(value = "X-Tenant-Id", required = false) Long tenantId,
            HttpServletRequest request) {
        Long resolvedTenant = command.tenantId() != null ? command.tenantId() : tenantId;
        AuthService.SignInResult result = authService.signIn(
                command.username(),
                command.password(),
                resolvedTenant,
                command.deviceType(),
                resolveClientIp(request),
                request.getHeader("User-Agent"),
                command.captchaId(),
                command.captchaCode()
        );
        return ApiResponse.ok(result);
    }

    @Operation(summary = "退出当前登录会话")
    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request) {
        authService.signOut(resolveClientIp(request));
        return ApiResponse.ok();
    }

    @Operation(summary = "续期当前 Sa-Token 会话并刷新主体权限快照")
    @PostMapping("/refresh")
    public ApiResponse<AuthService.SignInResult> refresh() {
        return ApiResponse.ok(authService.refreshSession());
    }

    @Operation(summary = "获取当前登录主体（含角色、按钮权限与行级数据范围）")
    @GetMapping("/me")
    public ApiResponse<AuthSubject> me() {
        return ApiResponse.ok(authService.currentSubject());
    }

    @Operation(summary = "当前用户自助修改登录密码（强口令校验）")
    @RepeatSubmit(intervalMs = 2000L)
    @PutMapping("/password")
    public ApiResponse<Void> changePassword(
            @Valid @RequestBody ChangePasswordCommand command,
            HttpServletRequest request) {
        authService.changeOwnPassword(command.currentPassword(), command.newPassword(), resolveClientIp(request));
        return ApiResponse.ok();
    }

    @Operation(summary = "当前用户更新个人基础资料")
    @RepeatSubmit(intervalMs = 1500L)
    @PutMapping("/profile")
    public ApiResponse<AuthSubject> updateProfile(
            @Valid @RequestBody UpdateProfileCommand command,
            HttpServletRequest request) {
        return ApiResponse.ok(authService.updateOwnProfile(
                command.displayName(), command.email(), resolveClientIp(request)));
    }

    @Operation(summary = "查看在线会话列表")
    @SaCheckPermission("iam:session:view")
    @GetMapping("/sessions")
    public ApiResponse<List<AuthService.OnlineSessionSummary>> sessions() {
        return ApiResponse.ok(authService.listOnlineSessions());
    }

    @Operation(summary = "强制踢出指定用户在线会话")
    @SaCheckPermission("iam:session:kick")
    @PostMapping("/sessions/{userId}/kick")
    public ApiResponse<Void> kick(@PathVariable Long userId, HttpServletRequest request) {
        authService.kickoutUser(userId, resolveClientIp(request));
        return ApiResponse.ok();
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (trustForwardHeaders) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                for (String part : forwarded.split(",")) {
                    String candidate = part.trim();
                    if (!candidate.isEmpty()) {
                        return candidate;
                    }
                }
            }
        }
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }

    /**
     * 登录请求契约（100% 净室独立命名）。
     */
    public record SignInCommand(
            @NotBlank(message = "用户名不能为空") String username,
            @NotBlank(message = "密码不能为空") String password,
            String deviceType,
            Long tenantId,
            String captchaId,
            String captchaCode
    ) {
    }

    public record ChangePasswordCommand(
            @NotBlank(message = "当前原密码不能为空") String currentPassword,
            @NotBlank(message = "新密码不能为空") String newPassword
    ) {
    }

    public record UpdateProfileCommand(
            @NotBlank(message = "显示姓名不能为空") String displayName,
            String email
    ) {
    }
}
