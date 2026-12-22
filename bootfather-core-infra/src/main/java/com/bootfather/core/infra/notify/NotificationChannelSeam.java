package com.bootfather.core.infra.notify;

import java.time.Instant;
import java.util.Map;

/**
 * 短信与邮件外发通知能力缝隙（Capability Seam）。
 *
 * <p>默认由 {@link LoggingFallbackNotificationProvider} 承载，确保零静默外发；
 * 生产环境可替换为阿里云 SMS / 腾讯云 SMS / SMTP / Resend 商业适配实现。</p>
 */
public interface NotificationChannelSeam {

    /**
     * 当前通知通道提供者编码。
     *
     * @return 提供者编码
     */
    String providerCode();

    /**
     * 发送模板短信。
     *
     * @param phone        目标手机号
     * @param templateCode 模板编码
     * @param params       模板变量映射
     * @return 发送回执
     */
    NotificationReceipt sendSms(String phone, String templateCode, Map<String, String> params);

    /**
     * 发送 HTML 邮件。
     *
     * @param to       收件人邮箱
     * @param subject  邮件主题
     * @param htmlBody 邮件正文
     * @return 发送回执
     */
    NotificationReceipt sendEmail(String to, String subject, String htmlBody);

    /**
     * 通知发送回执记录。
     */
    record NotificationReceipt(
            String channel,
            String providerCode,
            String messageId,
            boolean delivered,
            Instant sentAt
    ) {
    }
}
