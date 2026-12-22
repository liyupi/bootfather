package com.bootfather.module.social.seam;

/**
 * 第三方 OAuth2 / SSO 授权码换取得到的外部身份档案值对象。
 *
 * @param providerCode     渠道编码（WECHAT_MP / WECOM / DINGTALK / FEISHU）
 * @param openId           渠道应用内唯一标识
 * @param unionId          跨应用统一标识
 * @param externalNickname 外部昵称
 * @param simulated        是否由无密钥离线确定性仿真模式换取
 */
public record SocialIdentityProfile(
        String providerCode,
        String openId,
        String unionId,
        String externalNickname,
        boolean simulated
) {
}
