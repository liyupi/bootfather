package com.bootfather.core.infra.notify;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 默认零外发日志回退通知实现（Zero Telemetry & Zero Silent Outbound）。
 *
 * <p>仅在本地日志脱敏记录发送意图并返回模拟回执，绝不在未经显式配置的情况下连接外部短信或邮件网关。</p>
 */
public class LoggingFallbackNotificationProvider implements NotificationChannelSeam {

    private static final Logger log = LoggerFactory.getLogger(LoggingFallbackNotificationProvider.class);

    @Override
    public String providerCode() {
        return "logging-fallback";
    }

    @Override
    public NotificationReceipt sendSms(String phone, String templateCode, Map<String, String> params) {
        String messageId = "sms-local-" + UUID.randomUUID().toString().substring(0, 8);
        log.info("[NotificationFallback:SMS] id={} to={} template={} paramKeys={}",
                messageId, maskPhone(phone), templateCode, params == null ? "[]" : params.keySet());
        return new NotificationReceipt("SMS", providerCode(), messageId, true, Instant.now());
    }

    @Override
    public NotificationReceipt sendEmail(String to, String subject, String htmlBody) {
        String messageId = "mail-local-" + UUID.randomUUID().toString().substring(0, 8);
        log.info("[NotificationFallback:EMAIL] id={} to={} subject={} bodyLength={}",
                messageId, maskEmail(to), subject, htmlBody == null ? 0 : htmlBody.length());
        return new NotificationReceipt("EMAIL", providerCode(), messageId, true, Instant.now());
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return "****";
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private String maskEmail(String email) {
        if (email == null || !email.contains("@")) {
            return "***";
        }
        int at = email.indexOf('@');
        if (at <= 2) {
            return "*" + email.substring(at);
        }
        return email.substring(0, 2) + "***" + email.substring(at);
    }
}
