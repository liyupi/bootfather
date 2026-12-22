package com.bootfather.module.social.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 第三方社交账号绑定与企业群机器人配置实体（对应表 {@code bf_social_binding}）。
 */
@TableName("bf_social_binding")
public class SocialBindingEntity extends AuditableEntity {

    /** 绑定的平台用户主键。 */
    private Long userId;

    /** 第三方渠道编码（WECHAT_MP / WECOM / DINGTALK / FEISHU）。 */
    private String providerCode;

    /** 第三方应用内用户唯一标识（OpenId / UserId）。 */
    private String openId;

    /** 第三方跨应用统一标识（UnionId / CorpId）。 */
    private String unionId;

    /** 第三方平台展示昵称。 */
    private String externalNickname;

    /** 可选绑定的企业群机器人 Webhook 地址（支持 {@code mock://} 离线仿真）。 */
    private String botWebhookUrl;

    /** 绑定状态（BOUND / ACTIVE / UNBOUND）。 */
    private String status;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getOpenId() {
        return openId;
    }

    public void setOpenId(String openId) {
        this.openId = openId;
    }

    public String getUnionId() {
        return unionId;
    }

    public void setUnionId(String unionId) {
        this.unionId = unionId;
    }

    public String getExternalNickname() {
        return externalNickname;
    }

    public void setExternalNickname(String externalNickname) {
        this.externalNickname = externalNickname;
    }

    public String getBotWebhookUrl() {
        return botWebhookUrl;
    }

    public void setBotWebhookUrl(String botWebhookUrl) {
        this.botWebhookUrl = botWebhookUrl;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
