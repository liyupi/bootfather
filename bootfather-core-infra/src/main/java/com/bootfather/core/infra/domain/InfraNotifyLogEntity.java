package com.bootfather.core.infra.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 邮件/短信/企微外发通知审计记录实体（对应表 {@code bf_infra_notify_log}）。
 */
@TableName("bf_infra_notify_log")
public class InfraNotifyLogEntity extends AuditableEntity {

    /** 通知通道类型（EMAIL / SMS / WECHAT / DINGTALK）。 */
    private String channelType;

    /** 收件人邮箱、手机号或目标地址。 */
    private String recipient;

    /** 邮件主题或短信模板编码。 */
    private String subject;

    /** 通知正文脱敏摘要（截断至 500 字符）。 */
    private String contentDigest;

    /** 发送状态（SUCCESS / FAILED）。 */
    private String sendStatus;

    /** 实际执行通知的通道提供者编码（如 smtp-mail / logging-fallback）。 */
    private String providerCode;

    /** 失败时的诊断错误信息摘要。 */
    private String errorMessage;

    public String getChannelType() {
        return channelType;
    }

    public void setChannelType(String channelType) {
        this.channelType = channelType;
    }

    public String getRecipient() {
        return recipient;
    }

    public void setRecipient(String recipient) {
        this.recipient = recipient;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getContentDigest() {
        return contentDigest;
    }

    public void setContentDigest(String contentDigest) {
        this.contentDigest = contentDigest;
    }

    public String getSendStatus() {
        return sendStatus;
    }

    public void setSendStatus(String sendStatus) {
        this.sendStatus = sendStatus;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
