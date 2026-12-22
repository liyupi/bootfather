package com.bootfather.module.social.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.module.social.config.SocialSsoPluginProperties;
import com.bootfather.module.social.seam.SocialAuthProvider;
import com.bootfather.module.social.seam.SocialIdentityProfile;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 钉钉 OAuth2 v1.0 企业单点登录渠道实现（{@code DINGTALK}）。
 *
 * <p>遵循钉钉开放平台最新 OAuth2 v1.0 官方接口：
 * <ol>
 *   <li>授权页：{@code https://login.dingtalk.com/oauth2/auth}；</li>
 *   <li>换取用户访问令牌：{@code POST /v1.0/oauth2/userAccessToken}；</li>
 *   <li>查询个人通讯录档案：{@code GET /v1.0/contact/users/me}（Header {@code x-acs-dingtalk-access-token}）。</li>
 * </ol>
 * 配置真实 {@code dingtalkClientSecret} 后强制走真实 HTTP 校验且拒绝 {@code sim_code_*}；
 * 未配置密钥时仅在显式开启 {@code allowSimulation=true} 时允许离线仿真。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class DingTalkSocialAuthProvider implements SocialAuthProvider {

    public static final String PROVIDER_CODE = "DINGTALK";

    private final SocialSsoPluginProperties properties;
    private final ObjectMapper objectMapper;

    public DingTalkSocialAuthProvider(SocialSsoPluginProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public DingTalkSocialAuthProvider(SocialSsoPluginProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public String displayName() {
        return "钉钉企业 SSO";
    }

    @Override
    public String buildAuthorizeUrl(String state, String redirectUri) {
        return "https://login.dingtalk.com/oauth2/auth"
                + "?redirect_uri=" + SocialProviderSupport.urlEncode(redirectUri)
                + "&response_type=code"
                + "&client_id=" + SocialProviderSupport.urlEncode(properties.getDingtalkClientId())
                + "&scope=openid"
                + "&state=" + SocialProviderSupport.urlEncode(state)
                + "&prompt=consent";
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
        if (!hasRealCredentials()) {
            if (!adminSimulationFallback) {
                SocialProviderSupport.assertSimulationAllowed(PROVIDER_CODE, properties.isAllowSimulation());
            }
            String token = SocialProviderSupport.shortSha256(PROVIDER_CODE, authCode);
            String openId = "dt_open_" + token;
            String unionId = "dt_union_" + SocialProviderSupport.shortSha256(PROVIDER_CODE + ":union", authCode);
            String nickname = SocialProviderSupport.resolveNickname(fallbackNickname, "钉钉成员", token);
            return new SocialIdentityProfile(PROVIDER_CODE, openId, unionId, nickname, true);
        }
        SocialProviderSupport.rejectSimCodeInLiveMode(PROVIDER_CODE, authCode);

        RestClient client = buildRestClient();
        String apiBase = stripTrailingSlash(properties.getDingtalkApiBaseUrl(), "https://api.dingtalk.com");

        Map<String, Object> tokenPayload = new LinkedHashMap<>();
        tokenPayload.put("clientId", properties.getDingtalkClientId().trim());
        tokenPayload.put("clientSecret", properties.getDingtalkClientSecret().trim());
        tokenPayload.put("code", authCode.trim());
        tokenPayload.put("grantType", "authorization_code");

        try {
            String tokenResp = client.post()
                    .uri(apiBase + "/v1.0/oauth2/userAccessToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(tokenPayload))
                    .retrieve()
                    .body(String.class);
            JsonNode tokenJson = objectMapper.readTree(tokenResp == null ? "{}" : tokenResp);
            String accessToken = tokenJson.path("accessToken").asString("");
            if (accessToken.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "钉钉 OAuth2 换取 userAccessToken 失败: " + tokenResp);
            }

            String userResp = client.get()
                    .uri(apiBase + "/v1.0/contact/users/me")
                    .header("x-acs-dingtalk-access-token", accessToken)
                    .retrieve()
                    .body(String.class);
            JsonNode userJson = objectMapper.readTree(userResp == null ? "{}" : userResp);
            String openId = userJson.path("openId").asString("");
            String unionId = userJson.path("unionId").asString(openId);
            String nick = userJson.path("nick").asString("");
            if (openId.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "钉钉 OAuth2 获取用户信息缺少 openId: " + userResp);
            }
            String resolvedNick = !nick.isBlank() ? nick : (fallbackNickname == null ? "钉钉用户" : fallbackNickname);
            return new SocialIdentityProfile(PROVIDER_CODE, openId, unionId, resolvedNick, false);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用钉钉 OAuth2 v1.0 接口失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 通过官方 {@code POST /v1.0/oauth2/accessToken} 校验企业应用凭证是否可用，返回应用令牌有效期（秒）。
     *
     * @return 应用凭证有效时返回大于 0 的 {@code expireIn} 秒数
     */
    public long verifyAppCredentials() {
        if (!hasRealCredentials()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "尚未配置钉钉 ClientId 与 ClientSecret");
        }
        RestClient client = buildRestClient();
        String apiBase = stripTrailingSlash(properties.getDingtalkApiBaseUrl(), "https://api.dingtalk.com");
        Map<String, Object> payload = Map.of(
                "appKey", properties.getDingtalkClientId().trim(),
                "appSecret", properties.getDingtalkClientSecret().trim());
        try {
            String resp = client.post()
                    .uri(apiBase + "/v1.0/oauth2/accessToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(payload))
                    .retrieve()
                    .body(String.class);
            JsonNode root = objectMapper.readTree(resp == null ? "{}" : resp);
            if (root.path("accessToken").asString("").isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "钉钉应用凭证校验失败: " + resp);
            }
            return root.path("expireIn").asLong(7200L);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用钉钉应用凭证接口失败: " + ex.getMessage(), ex);
        }
    }

    private boolean hasRealCredentials() {
        return properties.getDingtalkClientId() != null && !properties.getDingtalkClientId().isBlank()
                && properties.getDingtalkClientSecret() != null && !properties.getDingtalkClientSecret().isBlank();
    }

    private RestClient buildRestClient() {
        int timeout = Math.min(30, Math.max(3, properties.getBotTimeoutSeconds()));
        return SocialProviderSupport.buildRestClient(timeout);
    }

    private String stripTrailingSlash(String raw, String fallback) {
        String value = (raw == null || raw.isBlank()) ? fallback : raw.trim();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
