package com.bootfather.module.social.seam;

/**
 * 社交登录与企业单点登录（SSO）能力缝隙（Capability Seam）。
 *
 * <p>统一抽象微信、企业微信、钉钉与飞书的 OAuth2 授权链接拼接与授权码换取档案流程。</p>
 */
public interface SocialAuthProvider {

    /**
     * 返回渠道唯一编码（{@code WECHAT_MP} / {@code WECOM} / {@code DINGTALK} / {@code FEISHU}）。
     *
     * @return 渠道编码
     */
    String providerCode();

    /**
     * 返回渠道中文展示名称。
     *
     * @return 展示名称
     */
    String displayName();

    /**
     * 构造符合对应平台 OAuth2 / SSO 协议的授权跳转链接。
     *
     * @param state       防 CSRF 随机状态码
     * @param redirectUri 授权回调地址
     * @return 完整授权跳转 URL
     */
    String buildAuthorizeUrl(String state, String redirectUri);

    /**
     * 使用回调授权码换取外部用户身份档案（仅在未配置真实密钥且显式开启 {@code allowSimulation=true} 时允许离线仿真）。
     *
     * @param authCode         回调授权码
     * @param fallbackNickname 离线仿真时的默认昵称
     * @return 外部身份档案
     */
    SocialIdentityProfile exchangeCode(String authCode, String fallbackNickname);

    /**
     * 使用回调授权码与实际 {@code redirectUri} 换取外部用户身份档案。
     *
     * @param authCode         回调授权码
     * @param fallbackNickname 默认展示昵称
     * @param redirectUri      授权阶段实际使用的回调地址（供飞书等严格校验 redirect_uri 一致性的渠道透传）
     * @return 外部身份档案
     */
    default SocialIdentityProfile exchangeCode(String authCode, String fallbackNickname, String redirectUri) {
        return exchangeCode(authCode, fallbackNickname);
    }

    /**
     * 仅供已鉴权管理端测试绑定接口使用：若已配置真实密钥则仍强制执行真实 OAuth2 校验（绝不放行 {@code sim_code_*}），
     * 仅在未配置密钥时生成确定性测试绑定档案。
     *
     * @param authCode         回调授权码
     * @param fallbackNickname 默认昵称
     * @param redirectUri      可选回调地址
     * @return 外部身份档案
     */
    default SocialIdentityProfile exchangeCodeForAdminBinding(String authCode,
                                                              String fallbackNickname,
                                                              String redirectUri) {
        return exchangeCode(authCode, fallbackNickname, redirectUri);
    }
}
