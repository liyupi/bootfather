package com.bootfather.module.social.web;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.module.social.bot.EnterpriseBotNotifier;
import com.bootfather.module.social.service.SocialSsoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 社交 SSO 账号绑定与企业群机器人通知 REST 接口（微信 / 企业微信 / 钉钉 / 飞书）。
 */
@Tag(name = "Plugin - Social SSO & Bots", description = "微信 / 企微 / 钉钉 / 飞书 OAuth2 账号绑定与群机器人通知")
@RestController
@RequestMapping("/api/v1/plugins/social")
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class SocialSsoController {

    private final SocialSsoService socialSsoService;

    public SocialSsoController(SocialSsoService socialSsoService) {
        this.socialSsoService = socialSsoService;
    }

    @Operation(summary = "查询平台已注册的社交 SSO 渠道清单")
    @SaCheckPermission("plugin:social:read")
    @GetMapping("/providers")
    public ApiResponse<List<SocialSsoService.SocialProviderView>> listProviders() {
        return ApiResponse.ok(socialSsoService.listProviders());
    }

    @Operation(summary = "查询当前租户的第三方社交账号绑定列表")
    @SaCheckPermission("plugin:social:read")
    @GetMapping("/bindings")
    public ApiResponse<List<SocialSsoService.SocialBindingView>> listBindings(
            @RequestParam(required = false) Long userId) {
        return ApiResponse.ok(socialSsoService.listBindings(userId));
    }

    @Operation(summary = "生成微信 / 企微 / 钉钉 / 飞书 OAuth2 授权跳转链接")
    @SaCheckPermission("plugin:social:read")
    @PostMapping("/bindings/authorize-url")
    public ApiResponse<SocialSsoService.AuthorizeUrlView> buildAuthorizeUrl(
            @Valid @RequestBody AuthorizeUrlRequest request) {
        SocialSsoService.AuthorizeUrlCommand cmd = new SocialSsoService.AuthorizeUrlCommand(
                request.providerCode(),
                request.state(),
                request.redirectUri()
        );
        return ApiResponse.ok(socialSsoService.buildAuthorizeUrl(cmd));
    }

    @Operation(summary = "模拟/执行第三方授权回调并绑定当前账号")
    @SaCheckPermission("plugin:social:write")
    @PostMapping("/bindings/callback-simulate")
    public ApiResponse<SocialSsoService.SocialBindingView> simulateCallback(
            @Valid @RequestBody CallbackSimulateRequest request) {
        SocialSsoService.CallbackSimulateCommand cmd = new SocialSsoService.CallbackSimulateCommand(
                request.providerCode(),
                request.authCode(),
                request.externalNickname(),
                request.userId(),
                request.botWebhookUrl(),
                request.redirectUri()
        );
        return ApiResponse.ok(socialSsoService.simulateCallbackAndBind(cmd));
    }

    @Operation(summary = "使用公开登录返回的一次性 tempBindToken 将第三方账号绑定至当前登录用户")
    @SaCheckLogin
    @PostMapping("/bind-ticket")
    public ApiResponse<SocialSsoService.SocialBindingView> bindByTicket(
            @Valid @RequestBody BindTicketRequest request) {
        AuthSubject subject = AuthContextHelper.requireSubject();
        return ApiResponse.ok(socialSsoService.completeBindFromTicket(subject, request.tempBindToken()));
    }

    @Operation(summary = "解除指定第三方社交账号绑定")
    @SaCheckPermission("plugin:social:write")
    @DeleteMapping("/bindings/{id}")
    public ApiResponse<Void> deleteBinding(@PathVariable Long id) {
        socialSsoService.deleteBinding(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "向企业微信 / 钉钉 / 飞书群机器人发送 Markdown 通知卡片")
    @SaCheckPermission("plugin:social:write")
    @PostMapping("/bot/notify")
    public ApiResponse<EnterpriseBotNotifier.BotNotifyResult> notifyBot(
            @Valid @RequestBody BotNotifyRequest request) {
        String resolvedContent = request.resolvedMarkdownContent();
        if (resolvedContent == null || resolvedContent.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "Markdown 通知正文不能为空");
        }
        SocialSsoService.BotNotifyCommand cmd = new SocialSsoService.BotNotifyCommand(
                request.resolvedChannelCode(),
                request.webhookUrl(),
                request.bindingId(),
                request.title(),
                resolvedContent
        );
        return ApiResponse.ok(socialSsoService.notifyBot(cmd));
    }

    public record AuthorizeUrlRequest(
            @NotBlank(message = "渠道编码不能为空") String providerCode,
            String state,
            String redirectUri
    ) {
    }

    public record CallbackSimulateRequest(
            @NotBlank(message = "渠道编码不能为空") String providerCode,
            String authCode,
            String externalNickname,
            Long userId,
            String botWebhookUrl,
            String redirectUri
    ) {
    }

    public record BindTicketRequest(
            @NotBlank(message = "临时绑定票据 tempBindToken 不能为空") String tempBindToken
    ) {
    }

    public record BotNotifyRequest(
            String channelCode,
            String providerCode,
            String webhookUrl,
            Long bindingId,
            @NotBlank(message = "通知标题不能为空") String title,
            String markdownContent,
            String content
    ) {
        /**
         * 优先取 {@code channelCode}，缺失时平滑回退兼容 {@code providerCode}。
         *
         * @return 规范前渠道编码
         */
        public String resolvedChannelCode() {
            return (channelCode != null && !channelCode.isBlank()) ? channelCode : providerCode;
        }

        /**
         * 优先取 {@code markdownContent}，缺失时平滑回退兼容 {@code content}。
         *
         * @return Markdown 通知正文
         */
        public String resolvedMarkdownContent() {
            return (markdownContent != null && !markdownContent.isBlank()) ? markdownContent : content;
        }
    }
}
