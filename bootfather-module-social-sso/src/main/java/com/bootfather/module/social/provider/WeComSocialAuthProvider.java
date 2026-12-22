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
 * 企业微信扫码 SSO 渠道实现（{@code WECOM}）。
 *
 * <p>遵循企业微信官方自建应用 OAuth2 身份认证接口：
 * <ol>
 *   <li>授权页：{@code https://login.work.weixin.qq.com/wwlogin/sso/login}；</li>
 *   <li>换取企业应用令牌：{@code GET /cgi-bin/gettoken}；</li>
 *   <li>按回调 code 换取成员身份：{@code GET /cgi-bin/auth/getuserinfo}。</li>
 * </ol>
 * 配置真实 {@code wecomCorpId + wecomAgentSecret} 时强制走真实 HTTP 校验且拒绝 {@code sim_code_*}；
 * 未配置密钥时仅在显式开启 {@code allowSimulation=true} 时允许离线仿真。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class WeComSocialAuthProvider implements SocialAuthProvider {

    public static final String PROVIDER_CODE = "WECOM";

    private final SocialSsoPluginProperties properties;
    private final ObjectMapper objectMapper;

    public WeComSocialAuthProvider(SocialSsoPluginProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public WeComSocialAuthProvider(SocialSsoPluginProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public String displayName() {
        return "企业微信 SSO";
    }

    @Override
    public String buildAuthorizeUrl(String state, String redirectUri) {
        return "https://login.work.weixin.qq.com/wwlogin/sso/login"
                + "?login_type=CorpApp"
                + "&appid=" + SocialProviderSupport.urlEncode(properties.getWecomCorpId())
                + "&agentid=" + SocialProviderSupport.urlEncode(properties.getWecomAgentId())
                + "&redirect_uri=" + SocialProviderSupport.urlEncode(redirectUri)
                + "&state=" + SocialProviderSupport.urlEncode(state);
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
        String openId = "wecom_uid_" + token;
        String unionId = properties.getWecomCorpId() + ":" + token.substring(0, 8);
        String nickname = SocialProviderSupport.resolveNickname(fallbackNickname, "企微成员", token);
        return new SocialIdentityProfile(PROVIDER_CODE, openId, unionId, nickname, true);
    }

    private SocialIdentityProfile exchangeCodeViaHttp(String authCode, String fallbackNickname) {
        RestClient client = SocialProviderSupport.buildRestClient(properties.getBotTimeoutSeconds());
        String apiBase = SocialProviderSupport.stripTrailingSlash(
                properties.getWecomApiBaseUrl(), "https://qyapi.weixin.qq.com");
        String corpId = properties.getWecomCorpId().trim();
        String agentSecret = properties.getWecomAgentSecret().trim();

        String tokenUrl = apiBase + "/cgi-bin/gettoken"
                + "?corpid=" + SocialProviderSupport.urlEncode(corpId)
                + "&corpsecret=" + SocialProviderSupport.urlEncode(agentSecret);

        try {
            String tokenResp = client.get().uri(tokenUrl).retrieve().body(String.class);
            JsonNode tokenJson = objectMapper.readTree(tokenResp == null ? "{}" : tokenResp);
            if (tokenJson.path("errcode").asInt(-1) != 0) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "企业微信获取 access_token 失败: "
                                + tokenJson.path("errmsg").asString("errcode=" + tokenJson.path("errcode").asInt(-1)));
            }
            String accessToken = tokenJson.path("access_token").asString("");
            if (accessToken.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "企业微信响应缺少 access_token");
            }

            String userUrl = apiBase + "/cgi-bin/auth/getuserinfo"
                    + "?access_token=" + SocialProviderSupport.urlEncode(accessToken)
                    + "&code=" + SocialProviderSupport.urlEncode(authCode);
            String userResp = client.get().uri(userUrl).retrieve().body(String.class);
            JsonNode userJson = objectMapper.readTree(userResp == null ? "{}" : userResp);
            if (userJson.path("errcode").asInt(-1) != 0) {
                throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED,
                        "企业微信换取用户身份失败: "
                                + userJson.path("errmsg").asString("errcode=" + userJson.path("errcode").asInt(-1)));
            }

            String userId = firstNonBlank(userJson, "userid", "UserId");
            String externalOpenId = firstNonBlank(userJson, "openid", "OpenId");
            String resolvedOpenId = !userId.isBlank() ? userId : externalOpenId;
            if (resolvedOpenId.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "企业微信 getuserinfo 响应缺少 userid 与 openid");
            }
            String unionId = corpId + ":" + resolvedOpenId;
            String nickname = (fallbackNickname != null && !fallbackNickname.isBlank())
                    ? fallbackNickname.trim()
                    : "企微成员(" + resolvedOpenId + ")";
            return new SocialIdentityProfile(PROVIDER_CODE, resolvedOpenId, unionId, nickname, false);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用企业微信 OAuth2 接口失败: " + SocialProviderSupport.sanitizeHttpErrorMessage(ex));
        }
    }

    private String firstNonBlank(JsonNode node, String primary, String fallback) {
        String p = node.path(primary).asString("");
        if (!p.isBlank()) {
            return p.trim();
        }
        return node.path(fallback).asString("").trim();
    }

    private boolean hasRealCredentials() {
        return properties.getWecomCorpId() != null && !properties.getWecomCorpId().isBlank()
                && properties.getWecomAgentSecret() != null && !properties.getWecomAgentSecret().isBlank();
    }
}
