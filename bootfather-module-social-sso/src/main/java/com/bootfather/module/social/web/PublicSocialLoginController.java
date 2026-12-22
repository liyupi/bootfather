package com.bootfather.module.social.web;

import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.web.guard.RateLimit;
import com.bootfather.module.social.service.SocialSsoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开社交 SSO 登录入口控制器（位于 {@code /api/v1/public/social/**} 显式公开路径，无需先登录）。
 *
 * <p>供登录页发起微信 / 企业微信 / 钉钉 / 飞书 OAuth2 授权跳转并完成回调换码登录：
 * 已绑定系统账号时直接签发 Sa-Token 会话；未绑定时返回 {@code UNBOUND} 与一次性临时绑定令牌。</p>
 */
@Tag(name = "Public - Social SSO Login", description = "公开社交 OAuth2 / 企微 / 钉钉 / 飞书免密登录入口")
@RestController
@RequestMapping("/api/v1/public/social")
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class PublicSocialLoginController {

    private final SocialSsoService socialSsoService;
    private final boolean trustForwardHeaders;

    /**
     * Spring 自动装配构造器，从安全基线配置读取是否信任反向代理 {@code X-Forwarded-For}。
     *
     * @param socialSsoService           社交 SSO 服务
     * @param securityPropertiesProvider 安全基线配置提供器
     */
    @Autowired
    public PublicSocialLoginController(SocialSsoService socialSsoService,
                                       ObjectProvider<SecurityBaselineProperties> securityPropertiesProvider) {
        this(socialSsoService,
                securityPropertiesProvider != null
                        && securityPropertiesProvider.getIfAvailable() != null
                        && securityPropertiesProvider.getIfAvailable().isTrustForwardHeaders());
    }

    /**
     * 单元测试兼容构造器（默认不信任 {@code X-Forwarded-For} 请求头）。
     *
     * @param socialSsoService 社交 SSO 服务
     */
    public PublicSocialLoginController(SocialSsoService socialSsoService) {
        this(socialSsoService, false);
    }

    /**
     * 单元测试完整构造器，支持显式配置是否信任反向代理透传的 {@code X-Forwarded-For}。
     *
     * @param socialSsoService    社交 SSO 服务
     * @param trustForwardHeaders 是否信任 {@code X-Forwarded-For}
     */
    public PublicSocialLoginController(SocialSsoService socialSsoService, boolean trustForwardHeaders) {
        this.socialSsoService = socialSsoService;
        this.trustForwardHeaders = trustForwardHeaders;
    }

    @Operation(summary = "查询公开可用的社交登录渠道列表")
    @GetMapping("/providers")
    public ApiResponse<List<SocialSsoService.SocialProviderView>> listPublicProviders() {
        return ApiResponse.ok(socialSsoService.listProviders());
    }

    @Operation(summary = "构建社交登录页 OAuth2 授权跳转链接")
    @RateLimit(maxRequests = 30, windowSeconds = 60)
    @PostMapping("/authorize-url")
    public ApiResponse<SocialSsoService.AuthorizeUrlView> buildPublicAuthorizeUrl(
            @Valid @RequestBody SocialSsoController.AuthorizeUrlRequest request) {
        // 公开匿名端点强制由服务端生成不可预测随机 state，拒绝外部自定义 state 防缓存注入/预测
        SocialSsoService.AuthorizeUrlCommand cmd = new SocialSsoService.AuthorizeUrlCommand(
                request.providerCode(),
                null,
                request.redirectUri()
        );
        return ApiResponse.ok(socialSsoService.buildAuthorizeUrl(cmd));
    }

    @Operation(summary = "通过社交 OAuth2 授权码公开登录（已绑定签发 Token，未绑定返回 UNBOUND 临时票据）")
    @RateLimit(maxRequests = 20, windowSeconds = 60)
    @PostMapping("/login")
    public ApiResponse<SocialSsoService.SocialLoginView> loginWithSocialCode(
            @Valid @RequestBody PublicSocialLoginRequest request,
            HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");
        SocialSsoService.PublicSocialLoginCommand cmd = new SocialSsoService.PublicSocialLoginCommand(
                request.providerCode(),
                request.authCode(),
                request.deviceType(),
                request.tenantId(),
                request.externalNickname(),
                request.redirectUri(),
                request.state()
        );
        return ApiResponse.ok(socialSsoService.publicSocialLogin(cmd, clientIp, userAgent));
    }

    private String extractClientIp(HttpServletRequest request) {
        if (trustForwardHeaders) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
        }
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }

    public record PublicSocialLoginRequest(
            @NotBlank(message = "providerCode 渠道编码不能为空") String providerCode,
            @NotBlank(message = "authCode OAuth2 授权码不能为空") String authCode,
            String deviceType,
            Long tenantId,
            String externalNickname,
            String redirectUri,
            String state
    ) {
    }
}
