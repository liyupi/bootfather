package com.bootfather.module.social.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.module.social.config.SocialSsoPluginProperties;
import com.bootfather.module.social.seam.SocialAuthProvider;
import com.bootfather.module.social.seam.SocialIdentityProfile;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 微信开放平台 / 公众平台 OAuth2 登录渠道实现（{@code WECHAT_MP}）。
 *
 * <p>遵循微信官方 OAuth2 授权规范：
 * <ol>
 *   <li>授权页：{@code https://open.weixin.qq.com/connect/qrconnect}；</li>
 *   <li>换取令牌与 openid：{@code GET /sns/oauth2/access_token}；</li>
 *   <li>获取用户资料：{@code GET /sns/userinfo}。</li>
 * </ol>
 * 配置真实 {@code appId + appSecret} 时强制走真实 HTTP 校验且拒绝 {@code sim_code_*}；
 * 未配置密钥时仅在显式开启 {@code allowSimulation=true} 时允许离线仿真。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class WeChatMpSocialAuthProvider implements SocialAuthProvider {

    public static final String PROVIDER_CODE = "WECHAT_MP";

    private final SocialSsoPluginProperties properties;
    private final ObjectMapper objectMapper;

    public WeChatMpSocialAuthProvider(SocialSsoPluginProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public WeChatMpSocialAuthProvider(SocialSsoPluginProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public String displayName() {
        return "微信开放平台 / 公众平台";
    }

    @Override
    public String buildAuthorizeUrl(String state, String redirectUri) {
        return "https://open.weixin.qq.com/connect/qrconnect"
                + "?appid=" + SocialProviderSupport.urlEncode(properties.resolveWechatAppId())
                + "&redirect_uri=" + SocialProviderSupport.urlEncode(redirectUri)
                + "&response_type=code"
                + "&scope=snsapi_login"
                + "&state=" + SocialProviderSupport.urlEncode(state)
                + "#wechat_redirect";
    }

    @Override
    public SocialIdentityProfile exchangeCode(String authCode, String fallbackNickname) {
        return exchangeCodeInternal(authCode, fallbackNickname, false);
    }

    @Override
    public SocialIdentityProfile exchangeCodeForAdminBinding(String authCode,
                                                             String fallbackNickname,
                                                             String redirectUri) {
        return exchangeCodeInternal(authCode, fallbackNickname, true);
    }

    private SocialIdentityProfile exchangeCodeInternal(String authCode,
                                                       String fallbackNickname,
                                                       boolean adminSimulationFallback) {
        if (hasRealCredentials()) {
            SocialProviderSupport.rejectSimCodeInLiveMode(PROVIDER_CODE, authCode);
            return exchangeCodeViaHttp(authCode.trim(), fallbackNickname);
        }
        if (!adminSimulationFallback) {
            SocialProviderSupport.assertSimulationAllowed(PROVIDER_CODE, properties.isAllowSimulation());
        }
        String token = SocialProviderSupport.shortSha256(PROVIDER_CODE, authCode);
        String openId = "wx_open_" + token;
        String unionId = "wx_union_" + SocialProviderSupport.shortSha256(PROVIDER_CODE + ":union", authCode);
        String nickname = SocialProviderSupport.resolveNickname(fallbackNickname, "微信用户", token);
        return new SocialIdentityProfile(PROVIDER_CODE, openId, unionId, nickname, true);
    }

    private SocialIdentityProfile exchangeCodeViaHttp(String authCode, String fallbackNickname) {
        RestClient client = SocialProviderSupport.buildRestClient(properties.getBotTimeoutSeconds());
        String apiBase = SocialProviderSupport.stripTrailingSlash(
                properties.getWechatApiBaseUrl(), "https://api.weixin.qq.com");
        String appId = properties.resolveWechatAppId().trim();
        String appSecret = properties.resolveWechatAppSecret().trim();

        String tokenUrl = apiBase + "/sns/oauth2/access_token"
                + "?appid=" + SocialProviderSupport.urlEncode(appId)
                + "&secret=" + SocialProviderSupport.urlEncode(appSecret)
                + "&code=" + SocialProviderSupport.urlEncode(authCode)
                + "&grant_type=authorization_code";

        try {
            String tokenResp = client.get().uri(tokenUrl).retrieve().body(String.class);
            JsonNode tokenJson = objectMapper.readTree(tokenResp == null ? "{}" : tokenResp);
            if (tokenJson.has("errcode") && tokenJson.path("errcode").asInt(0) != 0) {
                throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED,
                        "微信 OAuth2 换取 access_token 失败: "
                                + tokenJson.path("errmsg").asString("errcode=" + tokenJson.path("errcode").asInt()));
            }
            String accessToken = tokenJson.path("access_token").asString("");
            String openId = tokenJson.path("openid").asString("");
            String unionId = tokenJson.path("unionid").asString("");
            if (accessToken.isBlank() || openId.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "微信 OAuth2 响应缺少 access_token 或 openid");
            }

            String userInfoUrl = apiBase + "/sns/userinfo"
                    + "?access_token=" + SocialProviderSupport.urlEncode(accessToken)
                    + "&openid=" + SocialProviderSupport.urlEncode(openId)
                    + "&lang=zh_CN";
            String userResp = client.get().uri(userInfoUrl).retrieve().body(String.class);
            JsonNode userJson = objectMapper.readTree(userResp == null ? "{}" : userResp);
            if (userJson.has("errcode") && userJson.path("errcode").asInt(0) != 0) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "微信 OAuth2 获取用户信息失败: "
                                + userJson.path("errmsg").asString("errcode=" + userJson.path("errcode").asInt()));
            }
            String nickname = userJson.path("nickname").asString("");
            String userUnionId = userJson.path("unionid").asString("");
            String resolvedUnionId = !userUnionId.isBlank() ? userUnionId : (!unionId.isBlank() ? unionId : openId);
            String resolvedNick = !nickname.isBlank()
                    ? nickname
                    : (fallbackNickname != null && !fallbackNickname.isBlank() ? fallbackNickname.trim() : "微信用户");
            return new SocialIdentityProfile(PROVIDER_CODE, openId, resolvedUnionId, resolvedNick, false);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用微信 OAuth2 接口失败: " + SocialProviderSupport.sanitizeHttpErrorMessage(ex));
        }
    }

    private boolean hasRealCredentials() {
        String appId = properties.resolveWechatAppId();
        String appSecret = properties.resolveWechatAppSecret();
        return appId != null && !appId.isBlank() && appSecret != null && !appSecret.isBlank();
    }
}
