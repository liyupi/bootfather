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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 飞书（Lark）OAuth2 v2/v1 企业单点登录渠道实现（{@code FEISHU}）。
 *
 * <p>遵循飞书开放平台最新 OAuth2 官方规范：
 * <ol>
 *   <li>授权页：{@code https://accounts.feishu.cn/open-apis/authen/v1/authorize}；</li>
 *   <li>换取用户访问令牌：{@code POST /open-apis/authen/v2/oauth/token}；</li>
 *   <li>查询用户档案：{@code GET /open-apis/authen/v1/user_info}（Header {@code Authorization: Bearer <token>}）。</li>
 * </ol>
 * 配置真实 {@code feishuAppSecret} 后强制走真实 HTTP 校验且拒绝 {@code sim_code_*}；
 * 未配置密钥时仅在显式开启 {@code allowSimulation=true} 时允许离线仿真。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.social-sso",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class FeishuSocialAuthProvider implements SocialAuthProvider {

    public static final String PROVIDER_CODE = "FEISHU";

    private final SocialSsoPluginProperties properties;
    private final ObjectMapper objectMapper;

    public FeishuSocialAuthProvider(SocialSsoPluginProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public FeishuSocialAuthProvider(SocialSsoPluginProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public String displayName() {
        return "飞书企业 SSO";
    }

    @Override
    public String buildAuthorizeUrl(String state, String redirectUri) {
        return "https://accounts.feishu.cn/open-apis/authen/v1/authorize"
                + "?client_id=" + SocialProviderSupport.urlEncode(properties.getFeishuAppId())
                + "&redirect_uri=" + SocialProviderSupport.urlEncode(redirectUri)
                + "&state=" + SocialProviderSupport.urlEncode(state);
    }

    @Override
    public SocialIdentityProfile exchangeCode(String authCode, String fallbackNickname) {
        return exchangeCodeInternal(authCode, fallbackNickname, null, false);
    }

    @Override
    public SocialIdentityProfile exchangeCode(String authCode, String fallbackNickname, String redirectUri) {
        return exchangeCodeInternal(authCode, fallbackNickname, redirectUri, false);
    }

    @Override
    public SocialIdentityProfile exchangeCodeForAdminBinding(String authCode,
                                                             String fallbackNickname,
                                                             String redirectUri) {
        return exchangeCodeInternal(authCode, fallbackNickname, redirectUri, true);
    }

    private SocialIdentityProfile exchangeCodeInternal(String authCode,
                                                       String fallbackNickname,
                                                       String redirectUri,
                                                       boolean adminSimulationFallback) {
        if (!hasRealCredentials()) {
            if (!adminSimulationFallback) {
                SocialProviderSupport.assertSimulationAllowed(PROVIDER_CODE, properties.isAllowSimulation());
            }
            String token = SocialProviderSupport.shortSha256(PROVIDER_CODE, authCode);
            String openId = "fs_open_" + token;
            String unionId = "fs_union_" + SocialProviderSupport.shortSha256(PROVIDER_CODE + ":union", authCode);
            String nickname = SocialProviderSupport.resolveNickname(fallbackNickname, "飞书成员", token);
            return new SocialIdentityProfile(PROVIDER_CODE, openId, unionId, nickname, true);
        }
        SocialProviderSupport.rejectSimCodeInLiveMode(PROVIDER_CODE, authCode);

        RestClient client = buildRestClient();
        String apiBase = stripTrailingSlash(properties.getFeishuApiBaseUrl(), "https://open.feishu.cn");
        String resolvedRedirectUri = (redirectUri != null && !redirectUri.isBlank())
                ? redirectUri.trim()
                : properties.getDefaultRedirectUri();

        Map<String, Object> tokenPayload = new LinkedHashMap<>();
        tokenPayload.put("grant_type", "authorization_code");
        tokenPayload.put("client_id", properties.getFeishuAppId().trim());
        tokenPayload.put("client_secret", properties.getFeishuAppSecret().trim());
        tokenPayload.put("code", authCode.trim());
        tokenPayload.put("redirect_uri", resolvedRedirectUri);

        try {
            String tokenResp = client.post()
                    .uri(apiBase + "/open-apis/authen/v2/oauth/token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(tokenPayload))
                    .retrieve()
                    .body(String.class);
            JsonNode tokenJson = objectMapper.readTree(tokenResp == null ? "{}" : tokenResp);
            String accessToken = tokenJson.path("access_token").asString("");
            if (accessToken.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "飞书 OAuth2 换取 access_token 失败: " + tokenResp);
            }

            String userResp = client.get()
                    .uri(apiBase + "/open-apis/authen/v1/user_info")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            JsonNode userRoot = objectMapper.readTree(userResp == null ? "{}" : userResp);
            if (userRoot.path("code").asInt(-1) != 0) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "飞书 OAuth2 获取用户信息失败: " + userResp);
            }
            JsonNode data = userRoot.path("data");
            String openId = data.path("open_id").asString("");
            String unionId = data.path("union_id").asString(openId);
            String name = data.path("name").asString("");
            if (openId.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "飞书 OAuth2 获取用户信息缺少 open_id: " + userResp);
            }
            String resolvedName = !name.isBlank() ? name : (fallbackNickname == null ? "飞书用户" : fallbackNickname);
            return new SocialIdentityProfile(PROVIDER_CODE, openId, unionId, resolvedName, false);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用飞书 OAuth2 v2/v1 接口失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 通过官方 {@code POST /open-apis/auth/v3/tenant_access_token/internal} 校验飞书自建应用凭证，返回有效期（秒）。
     *
     * @return 应用凭证有效时返回大于 0 的 {@code expire} 秒数
     */
    public long verifyAppCredentials() {
        if (!hasRealCredentials()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "尚未配置飞书 AppId 与 AppSecret");
        }
        RestClient client = buildRestClient();
        String apiBase = stripTrailingSlash(properties.getFeishuApiBaseUrl(), "https://open.feishu.cn");
        Map<String, Object> payload = Map.of(
                "app_id", properties.getFeishuAppId().trim(),
                "app_secret", properties.getFeishuAppSecret().trim());
        try {
            String resp = client.post()
                    .uri(apiBase + "/open-apis/auth/v3/tenant_access_token/internal")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.writeValueAsString(payload))
                    .retrieve()
                    .body(String.class);
            JsonNode root = objectMapper.readTree(resp == null ? "{}" : resp);
            if (root.path("code").asInt(-1) != 0 || root.path("tenant_access_token").asString("").isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "飞书自建应用凭证校验失败: " + resp);
            }
            return root.path("expire").asLong(7200L);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用飞书 tenant_access_token 接口失败: " + ex.getMessage(), ex);
        }
    }

    private boolean hasRealCredentials() {
        return properties.getFeishuAppId() != null && !properties.getFeishuAppId().isBlank()
                && properties.getFeishuAppSecret() != null && !properties.getFeishuAppSecret().isBlank();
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
