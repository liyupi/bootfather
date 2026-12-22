package com.bootfather.module.social;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.auth.seam.IdentityDirectorySeam;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.auth.service.AuthService;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.cache.MultiLevelCacheService;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.module.social.bot.EnterpriseBotNotifier;
import com.bootfather.module.social.config.SocialSsoPluginProperties;
import com.bootfather.module.social.domain.SocialBindingEntity;
import com.bootfather.module.social.mapper.SocialBindingMapper;
import com.bootfather.module.social.provider.DingTalkSocialAuthProvider;
import com.bootfather.module.social.provider.FeishuSocialAuthProvider;
import com.bootfather.module.social.provider.WeChatMpSocialAuthProvider;
import com.bootfather.module.social.provider.WeComSocialAuthProvider;
import com.bootfather.module.social.seam.SocialIdentityProfile;
import com.bootfather.module.social.service.SocialSsoService;
import com.bootfather.module.social.web.PublicSocialLoginController;
import com.bootfather.module.social.web.SocialSsoController;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.ObjectMapper;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Stage 8 社交 SSO 授权 URL、离线换码与企业群机器人 WireMock Webhook 推送单元测试。
 */
class SocialSsoUnitTest {

    private static WireMockServer wireMock;
    private SocialSsoPluginProperties properties;
    private EnterpriseBotNotifier botNotifier;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @BeforeEach
    void setUp() {
        wireMock.resetAll();
        properties = new SocialSsoPluginProperties();
        botNotifier = new EnterpriseBotNotifier(
                new ObjectMapper(), properties, OutboundUrlGuard.allowLoopbackForTests());
    }

    @Test
    @DisplayName("All 4 social SSO providers generate valid OAuth2 authorize URLs and deterministic code exchange profiles")
    void authorizeUrlsAndExchangeAcrossAllFourChannels() {
        String state = "st_2026_test";
        String redirect = "https://bootfather.com/auth/social/callback";

        WeChatMpSocialAuthProvider wechat = new WeChatMpSocialAuthProvider(properties);
        WeComSocialAuthProvider wecom = new WeComSocialAuthProvider(properties);
        DingTalkSocialAuthProvider dingtalk = new DingTalkSocialAuthProvider(properties);
        FeishuSocialAuthProvider feishu = new FeishuSocialAuthProvider(properties);

        String wxUrl = wechat.buildAuthorizeUrl(state, redirect);
        assertThat(wxUrl).startsWith("https://open.weixin.qq.com/connect/qrconnect")
                .contains("state=" + state)
                .contains("redirect_uri=https%3A%2F%2Fbootfather.com");

        String wecomUrl = wecom.buildAuthorizeUrl(state, redirect);
        assertThat(wecomUrl).startsWith("https://login.work.weixin.qq.com/wwlogin/sso/login")
                .contains("agentid=" + properties.getWecomAgentId())
                .contains("state=" + state);

        String dtUrl = dingtalk.buildAuthorizeUrl(state, redirect);
        assertThat(dtUrl).startsWith("https://login.dingtalk.com/oauth2/auth")
                .contains("client_id=" + properties.getDingtalkClientId())
                .contains("state=" + state);

        String fsUrl = feishu.buildAuthorizeUrl(state, redirect);
        assertThat(fsUrl).startsWith("https://accounts.feishu.cn/open-apis/authen/v1/authorize")
                .contains("client_id=" + properties.getFeishuAppId())
                .contains("state=" + state);

        // Default allowSimulation=false MUST reject offline simulation when secrets are blank
        assertThat(properties.isAllowSimulation()).isFalse();
        assertThatThrownBy(() -> wechat.exchangeCode("auth-001", "微信测试员"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        assertThatThrownBy(() -> wecom.exchangeCode("auth-002", "企微测试员"))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> dingtalk.exchangeCode("auth-003", "钉钉测试员"))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> feishu.exchangeCode("auth-004", "飞书测试员"))
                .isInstanceOf(BootFatherException.class);

        // Explicitly enabling allowSimulation permits deterministic offline simulation when secrets are blank
        properties.setAllowSimulation(true);
        SocialIdentityProfile wxProfile = wechat.exchangeCode("auth-001", "微信测试员");
        assertThat(wxProfile.openId()).startsWith("wx_open_");
        assertThat(wxProfile.externalNickname()).isEqualTo("微信测试员");

        SocialIdentityProfile wecomProfile = wecom.exchangeCode("auth-002", "企微测试员");
        assertThat(wecomProfile.openId()).startsWith("wecom_uid_");

        SocialIdentityProfile dtProfile = dingtalk.exchangeCode("auth-003", "钉钉测试员");
        assertThat(dtProfile.openId()).startsWith("dt_open_");

        SocialIdentityProfile fsProfile = feishu.exchangeCode("auth-004", "飞书测试员");
        assertThat(fsProfile.openId()).startsWith("fs_open_");
    }

    @Test
    @DisplayName("EnterpriseBotNotifier dispatches channel-native Markdown cards to WeCom, DingTalk, and Feishu WireMock webhooks")
    void botWebhookDispatchAgainstWireMockAndOfflineMock() {
        wireMock.stubFor(WireMock.post(urlEqualTo("/bot/wecom"))
                .willReturn(aResponse().withStatus(200).withBody("{\"errcode\":0,\"errmsg\":\"ok\"}")));
        wireMock.stubFor(WireMock.post(urlEqualTo("/bot/dingtalk"))
                .willReturn(aResponse().withStatus(200).withBody("{\"errcode\":0,\"errmsg\":\"ok\"}")));
        wireMock.stubFor(WireMock.post(urlEqualTo("/bot/feishu"))
                .willReturn(aResponse().withStatus(200).withBody("{\"code\":0,\"msg\":\"success\"}")));

        EnterpriseBotNotifier.BotNotifyResult wecomRes = botNotifier.sendMarkdownCard(
                "WECOM", wireMock.baseUrl() + "/bot/wecom", "发版完成", "- **版本**：v0.8.0");
        assertThat(wecomRes.delivered()).isTrue();
        assertThat(wecomRes.simulated()).isFalse();
        assertThat(wecomRes.httpStatus()).isEqualTo(200);

        EnterpriseBotNotifier.BotNotifyResult dingRes = botNotifier.sendMarkdownCard(
                "DINGTALK", wireMock.baseUrl() + "/bot/dingtalk", "支付入账提醒", "- 订单号：BF001");
        assertThat(dingRes.delivered()).isTrue();
        assertThat(dingRes.httpStatus()).isEqualTo(200);

        EnterpriseBotNotifier.BotNotifyResult feishuRes = botNotifier.sendMarkdownCard(
                "FEISHU", wireMock.baseUrl() + "/bot/feishu", "高危 AI 工具审批", "请前往审批中心确认执行");
        assertThat(feishuRes.delivered()).isTrue();
        assertThat(feishuRes.httpStatus()).isEqualTo(200);

        List<LoggedRequest> wecomReqs = wireMock.findAll(postRequestedFor(urlEqualTo("/bot/wecom")));
        assertThat(wecomReqs).hasSize(1);
        assertThat(wecomReqs.get(0).getBodyAsString()).contains("\"msgtype\":\"markdown\"").contains("v0.8.0");

        List<LoggedRequest> dingReqs = wireMock.findAll(postRequestedFor(urlEqualTo("/bot/dingtalk")));
        assertThat(dingReqs).hasSize(1);
        assertThat(dingReqs.get(0).getBodyAsString()).contains("\"title\":\"支付入账提醒\"");

        List<LoggedRequest> feishuReqs = wireMock.findAll(postRequestedFor(urlEqualTo("/bot/feishu")));
        assertThat(feishuReqs).hasSize(1);
        assertThat(feishuReqs.get(0).getBodyAsString()).contains("\"msgtype\":\"interactive\"").contains("高危 AI 工具审批");

        EnterpriseBotNotifier.BotNotifyResult offlineRes = botNotifier.sendMarkdownCard(
                "WECOM", "mock://wecom/dev-group", "离线测试", "零外呼验证");
        assertThat(offlineRes.delivered()).isTrue();
        assertThat(offlineRes.simulated()).isTrue();
    }

    @Test
    @DisplayName("DingTalk v1.0 and Feishu v2/v1 providers execute real OAuth2 HTTP exchange when secrets are set")
    void dingtalkAndFeishuRealOAuth2FlowsAgainstWireMock() {
        wireMock.stubFor(WireMock.post(urlEqualTo("/v1.0/oauth2/userAccessToken"))
                .withRequestBody(WireMock.containing("\"grantType\":\"authorization_code\""))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"accessToken\":\"dt_live_token_123\",\"expireIn\":7200}")));
        wireMock.stubFor(WireMock.get(urlEqualTo("/v1.0/contact/users/me"))
                .withHeader("x-acs-dingtalk-access-token", WireMock.equalTo("dt_live_token_123"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"openId\":\"dt_real_open_99\",\"unionId\":\"dt_real_union_99\",\"nick\":\"钉钉真机成员\"}")));
        wireMock.stubFor(WireMock.post(urlEqualTo("/v1.0/oauth2/accessToken"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"accessToken\":\"dt_app_tok\",\"expireIn\":7200}")));

        wireMock.stubFor(WireMock.post(urlEqualTo("/open-apis/authen/v2/oauth/token"))
                .withRequestBody(WireMock.containing("\"grant_type\":\"authorization_code\""))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"fs_live_token_456\",\"expires_in\":7200}")));
        wireMock.stubFor(WireMock.get(urlEqualTo("/open-apis/authen/v1/user_info"))
                .withHeader("Authorization", WireMock.equalTo("Bearer fs_live_token_456"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":0,\"data\":{\"open_id\":\"ou_real_88\",\"union_id\":\"on_real_88\",\"name\":\"飞书真机成员\"}}")));
        wireMock.stubFor(WireMock.post(urlEqualTo("/open-apis/auth/v3/tenant_access_token/internal"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":0,\"tenant_access_token\":\"t-real-tok\",\"expire\":7200}")));

        SocialSsoPluginProperties liveProps = new SocialSsoPluginProperties();
        liveProps.setDingtalkClientId("ding_live_client");
        liveProps.setDingtalkClientSecret("ding_live_secret");
        liveProps.setDingtalkApiBaseUrl(wireMock.baseUrl());
        liveProps.setFeishuAppId("cli_live_app");
        liveProps.setFeishuAppSecret("fs_live_secret");
        liveProps.setFeishuApiBaseUrl(wireMock.baseUrl());

        DingTalkSocialAuthProvider dt = new DingTalkSocialAuthProvider(liveProps);
        SocialIdentityProfile dtProfile = dt.exchangeCode("real_dt_code", "fallback");
        assertThat(dtProfile.simulated()).isFalse();
        assertThat(dtProfile.openId()).isEqualTo("dt_real_open_99");
        assertThat(dtProfile.unionId()).isEqualTo("dt_real_union_99");
        assertThat(dtProfile.externalNickname()).isEqualTo("钉钉真机成员");
        assertThat(dt.verifyAppCredentials()).isEqualTo(7200L);

        FeishuSocialAuthProvider fs = new FeishuSocialAuthProvider(liveProps);
        String customRedirect = "https://console.bootfather.com/login/feishu-cb";
        SocialIdentityProfile fsProfile = fs.exchangeCode("real_fs_code", "fallback", customRedirect);
        assertThat(fsProfile.simulated()).isFalse();
        assertThat(fsProfile.openId()).isEqualTo("ou_real_88");
        assertThat(fsProfile.unionId()).isEqualTo("on_real_88");
        assertThat(fsProfile.externalNickname()).isEqualTo("飞书真机成员");
        assertThat(fs.verifyAppCredentials()).isEqualTo(7200L);
        List<LoggedRequest> fsTokenReqs = wireMock.findAll(postRequestedFor(urlEqualTo("/open-apis/authen/v2/oauth/token")));
        assertThat(fsTokenReqs).hasSize(1);
        assertThat(fsTokenReqs.get(0).getBodyAsString()).contains(customRedirect);

        // Even if allowSimulation=true, real credentials MUST reject sim_code_* prefix
        liveProps.setAllowSimulation(true);
        assertThatThrownBy(() -> dt.exchangeCode("sim_code_bypass", "hacker"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_UNAUTHORIZED));
        assertThatThrownBy(() -> fs.exchangeCode("sim_code_bypass", "hacker", customRedirect))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_UNAUTHORIZED));
    }

    @Test
    @DisplayName("WeChat MP and WeCom execute real HTTP OAuth2 code exchange and reject sim_code_* in live mode")
    void wechatMpAndWeComRealOAuth2FlowsAndRejectSimCode() {
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/sns/oauth2/access_token"))
                .withQueryParam("appid", WireMock.equalTo("wx_live_app"))
                .withQueryParam("secret", WireMock.equalTo("wx_live_secret"))
                .withQueryParam("code", WireMock.equalTo("wx_real_code"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"wx_tok_1\",\"openid\":\"wx_real_open_77\",\"unionid\":\"wx_real_u_77\"}")));
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/sns/userinfo"))
                .withQueryParam("access_token", WireMock.equalTo("wx_tok_1"))
                .withQueryParam("openid", WireMock.equalTo("wx_real_open_77"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"openid\":\"wx_real_open_77\",\"nickname\":\"微信真机用户\",\"unionid\":\"wx_real_u_77\"}")));

        wireMock.stubFor(WireMock.get(urlPathEqualTo("/cgi-bin/gettoken"))
                .withQueryParam("corpid", WireMock.equalTo("ww_live_corp"))
                .withQueryParam("corpsecret", WireMock.equalTo("ww_live_secret"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"errcode\":0,\"errmsg\":\"ok\",\"access_token\":\"wecom_tok_2\",\"expires_in\":7200}")));
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/cgi-bin/auth/getuserinfo"))
                .withQueryParam("access_token", WireMock.equalTo("wecom_tok_2"))
                .withQueryParam("code", WireMock.equalTo("wecom_real_code"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"errcode\":0,\"errmsg\":\"ok\",\"userid\":\"zhangsan_wecom\"}")));

        SocialSsoPluginProperties liveProps = new SocialSsoPluginProperties();
        liveProps.setAllowSimulation(true);
        liveProps.setWechatAppId("wx_live_app");
        liveProps.setWechatAppSecret("wx_live_secret");
        liveProps.setWechatApiBaseUrl(wireMock.baseUrl());
        liveProps.setWecomCorpId("ww_live_corp");
        liveProps.setWecomAgentSecret("ww_live_secret");
        liveProps.setWecomApiBaseUrl(wireMock.baseUrl());

        WeChatMpSocialAuthProvider wechat = new WeChatMpSocialAuthProvider(liveProps);
        SocialIdentityProfile wxProfile = wechat.exchangeCode("wx_real_code", "fallback");
        assertThat(wxProfile.simulated()).isFalse();
        assertThat(wxProfile.openId()).isEqualTo("wx_real_open_77");
        assertThat(wxProfile.unionId()).isEqualTo("wx_real_u_77");
        assertThat(wxProfile.externalNickname()).isEqualTo("微信真机用户");

        WeComSocialAuthProvider wecom = new WeComSocialAuthProvider(liveProps);
        SocialIdentityProfile wecomProfile = wecom.exchangeCode("wecom_real_code", "企微真机成员");
        assertThat(wecomProfile.simulated()).isFalse();
        assertThat(wecomProfile.openId()).isEqualTo("zhangsan_wecom");
        assertThat(wecomProfile.unionId()).isEqualTo("ww_live_corp:zhangsan_wecom");
        assertThat(wecomProfile.externalNickname()).isEqualTo("企微真机成员");

        // Real credentials mode MUST reject sim_code_* even when allowSimulation=true
        assertThatThrownBy(() -> wechat.exchangeCode("sim_code_wx_attack", "attacker"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_UNAUTHORIZED));
        assertThatThrownBy(() -> wecom.exchangeCode("sim_code_wecom_attack", "attacker"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_UNAUTHORIZED));
    }

    @Test
    @DisplayName("Public social login enforces TenantLifecycleSeam, CUSTOM DataScope, AuthService delegation & cached bind-ticket")
    void publicSocialLoginHandlesUnboundBoundSecurityAndBindTicket() {
        properties.setAllowSimulation(true);
        SocialBindingMapper bindingMapper = mock(SocialBindingMapper.class);
        IdentityDirectorySeam directory = mock(IdentityDirectorySeam.class);
        TenantLifecycleSeam tenantLifecycle = mock(TenantLifecycleSeam.class);
        MultiLevelCacheService cacheService = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-test", 100L, Duration.ofMinutes(10));

        @SuppressWarnings("unchecked")
        ObjectProvider<IdentityDirectorySeam> dirProvider = mock(ObjectProvider.class);
        when(dirProvider.getIfAvailable()).thenReturn(directory);
        @SuppressWarnings("unchecked")
        ObjectProvider<TenantLifecycleSeam> tenantProvider = mock(ObjectProvider.class);
        when(tenantProvider.getIfAvailable()).thenReturn(tenantLifecycle);
        @SuppressWarnings("unchecked")
        ObjectProvider<MultiLevelCacheService> cacheProvider = mock(ObjectProvider.class);
        when(cacheProvider.getIfAvailable()).thenReturn(cacheService);

        SocialSsoService service = new SocialSsoService(
                bindingMapper,
                List.of(new WeComSocialAuthProvider(properties)),
                botNotifier,
                properties,
                dirProvider,
                null,
                tenantProvider,
                cacheProvider
        ) {
            @Override
            protected IssuedSession issueSession(AuthSubject subject, String deviceType) {
                return new IssuedSession("satoken-social-" + subject.userId(), 86400L);
            }
        };

        // 1. Unbound account -> UNBOUND + cached tempBindToken -> completeBindFromTicket consumes it once
        when(bindingMapper.selectOne(any())).thenReturn(null);
        SocialSsoService.SocialLoginView unbound = service.publicSocialLogin(
                new SocialSsoService.PublicSocialLoginCommand("WECOM", "code-unbound-01", "WEB", 0L, "企微新成员"),
                "127.0.0.1", "JUnit");
        assertThat(unbound.status()).isEqualTo("UNBOUND");
        assertThat(unbound.accessToken()).isEmpty();
        assertThat(unbound.tempBindToken()).startsWith("bind_");
        assertThat(service.peekBindTicket(unbound.tempBindToken())).isNotNull();

        AuthSubject loginUser = new AuthSubject(
                401L, "eng_lead", "研发主管", 0L, 101L, Set.of(101L, 102L),
                List.of("DEPT_MANAGER"), List.of(), DataScopeLevel.CUSTOM, "WEB");
        SocialSsoService.SocialBindingView boundViaTicket = service.completeBindFromTicket(
                loginUser, unbound.tempBindToken());
        assertThat(boundViaTicket.userId()).isEqualTo(401L);
        assertThat(boundViaTicket.openId()).isEqualTo(unbound.openId());
        assertThat(boundViaTicket.status()).isEqualTo("BOUND");
        // Single-use ticket must reject replay
        assertThatThrownBy(() -> service.completeBindFromTicket(loginUser, unbound.tempBindToken()))
                .isInstanceOf(BootFatherException.class);

        // 2. Bound account in fallback path -> enforces 3-arg CUSTOM DataScope and TenantLifecycleSeam
        SocialBindingEntity boundEntity = new SocialBindingEntity();
        boundEntity.setUserId(401L);
        boundEntity.setProviderCode("WECOM");
        boundEntity.setOpenId(unbound.openId());
        boundEntity.setStatus("BOUND");
        when(bindingMapper.selectOne(any())).thenReturn(boundEntity);
        when(directory.findUserById(401L)).thenReturn(Optional.of(
                new IdentityDirectorySeam.UserCredential(401L, "eng_lead", "", "研发主管", 7L, 101L, true)));
        when(directory.loadRoleCodes(401L)).thenReturn(List.of("DEPT_MANAGER"));
        when(directory.loadPermissionCodes(401L)).thenReturn(List.of("iam:user:read"));
        when(directory.resolveDataScope(401L)).thenReturn(DataScopeLevel.CUSTOM);
        when(directory.resolveAccessibleDepartmentIds(401L, 101L, DataScopeLevel.CUSTOM))
                .thenReturn(Set.of(101L, 102L));

        SocialSsoService.SocialLoginView authed = service.publicSocialLogin(
                new SocialSsoService.PublicSocialLoginCommand("WECOM", "code-unbound-01", "WEB", 7L, "企微新成员"),
                "127.0.0.1", "JUnit");
        assertThat(authed.status()).isEqualTo("AUTHENTICATED");
        assertThat(authed.accessToken()).isEqualTo("satoken-social-401");
        assertThat(authed.subject().accessibleDeptIds()).containsExactlyInAnyOrder(101L, 102L);
        verify(tenantLifecycle).assertTenantActive(7L);
        verify(directory).recordLoginAttempt(any());

        // 3. Disabled tenant MUST be rejected in fallback path
        doThrow(new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "租户已停用"))
                .when(tenantLifecycle).assertTenantActive(7L);
        assertThatThrownBy(() -> service.publicSocialLogin(
                new SocialSsoService.PublicSocialLoginCommand("WECOM", "code-unbound-01", "WEB", 7L, "企微新成员"),
                "127.0.0.1", "JUnit"))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("租户已停用");

        // 4. When AuthService is available, publicSocialLogin delegates directly to AuthService.issueSessionForUserId
        AuthService authService = mock(AuthService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<AuthService> authProvider = mock(ObjectProvider.class);
        when(authProvider.getIfAvailable()).thenReturn(authService);
        when(authService.issueSessionForUserId(eq(401L), eq(7L), eq("WEB"), eq("10.0.0.1"), eq("Chrome")))
                .thenReturn(new AuthService.SignInResult("delegated-tok-401", 86400L, loginUser));

        SocialSsoService delegatedService = new SocialSsoService(
                bindingMapper,
                List.of(new WeComSocialAuthProvider(properties)),
                botNotifier,
                properties,
                dirProvider,
                authProvider,
                tenantProvider,
                cacheProvider
        );
        SocialSsoService.SocialLoginView delegatedRes = delegatedService.publicSocialLogin(
                new SocialSsoService.PublicSocialLoginCommand("WECOM", "code-unbound-01", "WEB", 7L, "企微新成员"),
                "10.0.0.1", "Chrome");
        assertThat(delegatedRes.status()).isEqualTo("AUTHENTICATED");
        assertThat(delegatedRes.accessToken()).isEqualTo("delegated-tok-401");
        verify(authService).issueSessionForUserId(401L, 7L, "WEB", "10.0.0.1", "Chrome");
    }

    @Test
    @DisplayName("P0-5, P0-12 & P1-3: Bot SSRF blocked, BotNotifyRequest dual aliases, WECHAT->WECHAT_MP, OAuth state & redirectUri")
    void p0HardeningBotSsrfAliasesOAuthStateAndOpenRedirect() {
        // 1. Strict EnterpriseBotNotifier blocks cloud metadata & loopback SSRF
        EnterpriseBotNotifier strictNotifier = new EnterpriseBotNotifier(new ObjectMapper(), properties);
        assertThatThrownBy(() -> strictNotifier.sendMarkdownCard(
                "WECOM", "http://169.254.169.254/latest/meta-data/", "SSRF", "probe"))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> strictNotifier.sendMarkdownCard(
                "WECOM", "http://127.0.0.1:8080/internal/hook", "SSRF", "probe"))
                .isInstanceOf(BootFatherException.class);

        // 2. SocialProviderView exposes enabled=true, WECHAT alias resolves WECHAT_MP, Open Redirect blocked
        properties.setAllowSimulation(true);
        SocialBindingMapper bindingMapper = mock(SocialBindingMapper.class);
        MultiLevelCacheService cacheService = new MultiLevelCacheService(
                null, new ObjectMapper(), "bf-social-test", 100L, Duration.ofMinutes(10));
        @SuppressWarnings("unchecked")
        ObjectProvider<MultiLevelCacheService> cacheProvider = mock(ObjectProvider.class);
        when(cacheProvider.getIfAvailable()).thenReturn(cacheService);

        SocialSsoService service = new SocialSsoService(
                bindingMapper,
                List.of(new WeChatMpSocialAuthProvider(properties), new WeComSocialAuthProvider(properties)),
                botNotifier,
                properties,
                null, null, null, cacheProvider
        );

        List<SocialSsoService.SocialProviderView> providers = service.listProviders();
        assertThat(providers).allSatisfy(p -> assertThat(p.enabled()).isTrue());

        // WECHAT alias normalizes cleanly to WECHAT_MP
        SocialSsoService.AuthorizeUrlView wxAuth = service.buildAuthorizeUrl(
                new SocialSsoService.AuthorizeUrlCommand("WECHAT", null, "http://localhost:5173/auth/social/callback"));
        assertThat(wxAuth.providerCode()).isEqualTo("WECHAT_MP");
        assertThat(wxAuth.state()).startsWith("bf_");

        // Open Redirect to untrusted external domain MUST be rejected
        assertThatThrownBy(() -> service.buildAuthorizeUrl(
                new SocialSsoService.AuthorizeUrlCommand("WECOM", "st_evil", "https://evil.example.com/steal")))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("redirectUri");

        // 3. OAuth2 CSRF state single-use consumption & provider mismatch protection
        when(bindingMapper.selectOne(any())).thenReturn(null);
        // Valid state succeeds once
        SocialSsoService.SocialLoginView loginOk = service.publicSocialLogin(
                new SocialSsoService.PublicSocialLoginCommand(
                        "WECHAT", "code-state-ok", "WEB", 0L, "微信用户", null, wxAuth.state()),
                "127.0.0.1", "JUnit");
        assertThat(loginOk.status()).isEqualTo("UNBOUND");
        assertThat(loginOk.providerCode()).isEqualTo("WECHAT_MP");

        // Replaying the same state MUST be rejected
        assertThatThrownBy(() -> service.publicSocialLogin(
                new SocialSsoService.PublicSocialLoginCommand(
                        "WECHAT_MP", "code-state-replay", "WEB", 0L, "微信用户", null, wxAuth.state()),
                "127.0.0.1", "JUnit"))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("state");

        // Forged unknown state MUST be rejected
        assertThatThrownBy(() -> service.publicSocialLogin(
                new SocialSsoService.PublicSocialLoginCommand(
                        "WECOM", "code-csrf", "WEB", 0L, "攻击者", null, "forged_state_999"),
                "127.0.0.1", "JUnit"))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("state");

        // 4. SocialSsoController accepts both {channelCode, markdownContent} and {providerCode, content}
        SocialSsoController controller = new SocialSsoController(service);
        var legacyResp = controller.notifyBot(new SocialSsoController.BotNotifyRequest(
                null, "WECOM", "mock://wecom/alias-test", null, "兼容测试", null, "正文内容"));
        assertThat(legacyResp.data().delivered()).isTrue();
        assertThat(legacyResp.data().channelCode()).isEqualTo("WECOM");

        var canonicalResp = controller.notifyBot(new SocialSsoController.BotNotifyRequest(
                "DINGTALK", null, "mock://ding/canonical-test", null, "标准测试", "标准正文", null));
        assertThat(canonicalResp.data().delivered()).isTrue();
        assertThat(canonicalResp.data().channelCode()).isEqualTo("DINGTALK");
    }

    @Test
    @DisplayName("PublicSocialLoginController ignores spoofed X-Forwarded-For by default and trusts it only when enabled")
    void publicSocialLoginControllerRespectsTrustForwardHeaders() {
        SocialSsoService mockService = mock(SocialSsoService.class);
        SocialSsoService.SocialLoginView dummyView = new SocialSsoService.SocialLoginView(
                "UNBOUND", "", 0L, null, "bind_tok", "WECOM", "wecom_open_1", "测试员", true);
        when(mockService.publicSocialLogin(any(), any(), any())).thenReturn(dummyView);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.42");
        req.addHeader("X-Forwarded-For", "203.0.113.99, 10.0.0.1");
        req.addHeader("User-Agent", "JUnit-Browser");

        PublicSocialLoginController.PublicSocialLoginRequest body =
                new PublicSocialLoginController.PublicSocialLoginRequest(
                        "WECOM", "code-xff-1", "WEB", 0L, "测试员", null, "st_1");

        // 1. Default constructor (trustForwardHeaders=false) MUST ignore spoofed X-Forwarded-For
        PublicSocialLoginController defaultController = new PublicSocialLoginController(mockService);
        defaultController.loginWithSocialCode(body, req);
        verify(mockService).publicSocialLogin(any(), eq("198.51.100.42"), eq("JUnit-Browser"));

        // 2. Spring ObjectProvider with default SecurityBaselineProperties (trustForwardHeaders=false) also ignores XFF
        SecurityBaselineProperties defaultProps = new SecurityBaselineProperties();
        @SuppressWarnings("unchecked")
        ObjectProvider<SecurityBaselineProperties> defaultProvider = mock(ObjectProvider.class);
        when(defaultProvider.getIfAvailable()).thenReturn(defaultProps);
        SocialSsoService mockServiceDefaultProps = mock(SocialSsoService.class);
        when(mockServiceDefaultProps.publicSocialLogin(any(), any(), any())).thenReturn(dummyView);
        PublicSocialLoginController providerDefaultController =
                new PublicSocialLoginController(mockServiceDefaultProps, defaultProvider);
        providerDefaultController.loginWithSocialCode(body, req);
        verify(mockServiceDefaultProps).publicSocialLogin(any(), eq("198.51.100.42"), eq("JUnit-Browser"));

        // 3. Explicit trustForwardHeaders=true trusts the left-most X-Forwarded-For IP from trusted proxy
        SecurityBaselineProperties trustedProps = new SecurityBaselineProperties();
        trustedProps.setTrustForwardHeaders(true);
        @SuppressWarnings("unchecked")
        ObjectProvider<SecurityBaselineProperties> trustedProvider = mock(ObjectProvider.class);
        when(trustedProvider.getIfAvailable()).thenReturn(trustedProps);
        SocialSsoService mockServiceTrusted = mock(SocialSsoService.class);
        when(mockServiceTrusted.publicSocialLogin(any(), any(), any())).thenReturn(dummyView);
        PublicSocialLoginController trustedController =
                new PublicSocialLoginController(mockServiceTrusted, trustedProvider);
        trustedController.loginWithSocialCode(body, req);
        verify(mockServiceTrusted).publicSocialLogin(any(), eq("203.0.113.99"), eq("JUnit-Browser"));
    }
}
