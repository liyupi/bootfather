package com.bootfather.module.social.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 社交 SSO 登录与企业协作群机器人插件配置属性（{@code bootfather.plugins.social-sso.*}）。
 */
@ConfigurationProperties(prefix = "bootfather.plugins.social-sso")
public class SocialSsoPluginProperties {

    /** 是否启用社交 SSO 与企业机器人插件（默认开启，关闭后零残留卸载）。 */
    private boolean enabled = true;

    /**
     * 是否允许在未配置真实 OAuth2 密钥时启用离线仿真公开登录（生产默认 {@code false} 严防未配置密钥时的免密身份伪造）。
     *
     * <p>即便开启本开关，只要渠道已配置真实密钥，也绝不允许通过 {@code sim_code_*} 前缀绕过真实 OAuth2 校验。</p>
     */
    private boolean allowSimulation = false;

    /** 微信公众平台 / 开放平台 AppId。 */
    private String wechatMpAppId = "wx_bootfather_demo";

    /** 微信公众平台 / 开放平台 AppSecret（留空且 {@code allowSimulation=false} 时拒绝公开换码）。 */
    private String wechatMpAppSecret = "";

    /** 微信 AppId 兼容别名（优先于 {@code wechatMpAppId}）。 */
    private String wechatAppId = "";

    /** 微信 AppSecret 兼容别名（优先于 {@code wechatMpAppSecret}）。 */
    private String wechatAppSecret = "";

    /** 微信开放平台 / 公众平台 OAuth2 API 根地址。 */
    private String wechatApiBaseUrl = "https://api.weixin.qq.com";

    /** 企业微信 CorpId。 */
    private String wecomCorpId = "ww_bootfather_demo";

    /** 企业微信自建应用 AgentId。 */
    private String wecomAgentId = "1000001";

    /** 企业微信自建应用 AgentSecret（配置后自动走真实 HTTP OAuth2 换码）。 */
    private String wecomAgentSecret = "";

    /** 企业微信 API 根地址。 */
    private String wecomApiBaseUrl = "https://qyapi.weixin.qq.com";

    /** 钉钉开放平台 ClientId (AppKey)。 */
    private String dingtalkClientId = "ding_bootfather_demo";

    /** 钉钉开放平台 ClientSecret (AppSecret，留空走离线确定性仿真)。 */
    private String dingtalkClientSecret = "";

    /** 钉钉开放平台新版 API 根地址。 */
    private String dingtalkApiBaseUrl = "https://api.dingtalk.com";

    /** 飞书开放平台 AppId (ClientId)。 */
    private String feishuAppId = "cli_bootfather_demo";

    /** 飞书开放平台 AppSecret (ClientSecret，留空走离线确定性仿真)。 */
    private String feishuAppSecret = "";

    /** 飞书开放平台 OpenAPI 根地址。 */
    private String feishuApiBaseUrl = "https://open.feishu.cn";

    /** OAuth2 授权默认回调地址。 */
    private String defaultRedirectUri = "https://bootfather.com/auth/social/callback";

    /** 允许的 OAuth2 回调 Origin 白名单（除 defaultRedirectUri / localhost / 127.0.0.1 / bootfather.com 外）。 */
    private List<String> allowedRedirectOrigins = new ArrayList<>();

    /** 企业群机器人 Webhook 与 OAuth2 换码 HTTP 调用超时（秒）。 */
    private int botTimeoutSeconds = 10;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isAllowSimulation() {
        return allowSimulation;
    }

    public void setAllowSimulation(boolean allowSimulation) {
        this.allowSimulation = allowSimulation;
    }

    public String getWechatMpAppId() {
        return wechatMpAppId;
    }

    public void setWechatMpAppId(String wechatMpAppId) {
        this.wechatMpAppId = wechatMpAppId;
    }

    public String getWechatMpAppSecret() {
        return wechatMpAppSecret;
    }

    public void setWechatMpAppSecret(String wechatMpAppSecret) {
        this.wechatMpAppSecret = wechatMpAppSecret;
    }

    public String getWechatAppId() {
        return wechatAppId;
    }

    public void setWechatAppId(String wechatAppId) {
        this.wechatAppId = wechatAppId;
    }

    public String getWechatAppSecret() {
        return wechatAppSecret;
    }

    public void setWechatAppSecret(String wechatAppSecret) {
        this.wechatAppSecret = wechatAppSecret;
    }

    /**
     * 解析生效的微信 AppId（优先使用 {@code wechatAppId}，否则回退 {@code wechatMpAppId}）。
     *
     * @return 生效的微信 AppId
     */
    public String resolveWechatAppId() {
        return (wechatAppId != null && !wechatAppId.isBlank()) ? wechatAppId : wechatMpAppId;
    }

    /**
     * 解析生效的微信 AppSecret（优先使用 {@code wechatAppSecret}，否则回退 {@code wechatMpAppSecret}）。
     *
     * @return 生效的微信 AppSecret
     */
    public String resolveWechatAppSecret() {
        return (wechatAppSecret != null && !wechatAppSecret.isBlank()) ? wechatAppSecret : wechatMpAppSecret;
    }

    public String getWechatApiBaseUrl() {
        return wechatApiBaseUrl;
    }

    public void setWechatApiBaseUrl(String wechatApiBaseUrl) {
        this.wechatApiBaseUrl = wechatApiBaseUrl;
    }

    public String getWecomCorpId() {
        return wecomCorpId;
    }

    public void setWecomCorpId(String wecomCorpId) {
        this.wecomCorpId = wecomCorpId;
    }

    public String getWecomAgentId() {
        return wecomAgentId;
    }

    public void setWecomAgentId(String wecomAgentId) {
        this.wecomAgentId = wecomAgentId;
    }

    public String getWecomAgentSecret() {
        return wecomAgentSecret;
    }

    public void setWecomAgentSecret(String wecomAgentSecret) {
        this.wecomAgentSecret = wecomAgentSecret;
    }

    public String getWecomApiBaseUrl() {
        return wecomApiBaseUrl;
    }

    public void setWecomApiBaseUrl(String wecomApiBaseUrl) {
        this.wecomApiBaseUrl = wecomApiBaseUrl;
    }

    public String getDingtalkClientId() {
        return dingtalkClientId;
    }

    public void setDingtalkClientId(String dingtalkClientId) {
        this.dingtalkClientId = dingtalkClientId;
    }

    public String getDingtalkClientSecret() {
        return dingtalkClientSecret;
    }

    public void setDingtalkClientSecret(String dingtalkClientSecret) {
        this.dingtalkClientSecret = dingtalkClientSecret;
    }

    public String getDingtalkApiBaseUrl() {
        return dingtalkApiBaseUrl;
    }

    public void setDingtalkApiBaseUrl(String dingtalkApiBaseUrl) {
        this.dingtalkApiBaseUrl = dingtalkApiBaseUrl;
    }

    public String getFeishuAppId() {
        return feishuAppId;
    }

    public void setFeishuAppId(String feishuAppId) {
        this.feishuAppId = feishuAppId;
    }

    public String getFeishuAppSecret() {
        return feishuAppSecret;
    }

    public void setFeishuAppSecret(String feishuAppSecret) {
        this.feishuAppSecret = feishuAppSecret;
    }

    public String getFeishuApiBaseUrl() {
        return feishuApiBaseUrl;
    }

    public void setFeishuApiBaseUrl(String feishuApiBaseUrl) {
        this.feishuApiBaseUrl = feishuApiBaseUrl;
    }

    public String getDefaultRedirectUri() {
        return defaultRedirectUri;
    }

    public void setDefaultRedirectUri(String defaultRedirectUri) {
        this.defaultRedirectUri = defaultRedirectUri;
    }

    public List<String> getAllowedRedirectOrigins() {
        return allowedRedirectOrigins;
    }

    public void setAllowedRedirectOrigins(List<String> allowedRedirectOrigins) {
        this.allowedRedirectOrigins = allowedRedirectOrigins == null
                ? new ArrayList<>() : new ArrayList<>(allowedRedirectOrigins);
    }

    public int getBotTimeoutSeconds() {
        return botTimeoutSeconds;
    }

    public void setBotTimeoutSeconds(int botTimeoutSeconds) {
        this.botTimeoutSeconds = botTimeoutSeconds;
    }
}
