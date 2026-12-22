package com.bootfather.core.infra.notify;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * 生产级真实 SMTP 邮件通道实现（兼容企业邮箱、阿里云邮件推送、SendGrid、Resend SMTP）。
 *
 * <p>仅当显式配置 {@code bootfather.notify.mail.enabled=true} 时激活；短信通道默认委托日志回退，
 * 方便企业后续按需接入阿里云/腾讯云短信 SDK。</p>
 */
public class SmtpMailNotificationProvider implements NotificationChannelSeam {

    private final NotificationMailProperties properties;
    private final JavaMailSenderImpl mailSender;
    private final LoggingFallbackNotificationProvider smsFallback = new LoggingFallbackNotificationProvider();

    public SmtpMailNotificationProvider(NotificationMailProperties properties) {
        this.properties = properties;
        this.mailSender = buildMailSender(properties);
    }

    @Override
    public String providerCode() {
        return "smtp-mail";
    }

    @Override
    public NotificationReceipt sendSms(String phone, String templateCode, Map<String, String> params) {
        return smsFallback.sendSms(phone, templateCode, params);
    }

    @Override
    public NotificationReceipt sendEmail(String to, String subject, String htmlBody) {
        if (to == null || to.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "收件人邮箱不能为空");
        }
        if (containsControlLineBreak(to) || containsControlLineBreak(subject)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "收件人邮箱或邮件主题不能包含换行或空字节控制字符");
        }
        if (properties.getHost() == null || properties.getHost().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "未配置 bootfather.notify.mail.host");
        }
        String fromAddr = resolveFromAddress();
        if (fromAddr == null || fromAddr.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "未配置发件人邮箱（bootfather.notify.mail.from 或 bootfather.notify.mail.username）");
        }
        String messageId = "smtp-" + UUID.randomUUID().toString().substring(0, 10);
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(fromAddr);
            helper.setTo(to.trim());
            helper.setSubject(subject == null ? "" : subject);
            helper.setText(htmlBody == null ? "" : htmlBody, true);
            mailSender.send(message);
            return new NotificationReceipt("EMAIL", providerCode(), messageId, true, Instant.now());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "SMTP 邮件发送失败: " + ex.getMessage(), ex);
        }
    }

    private String resolveFromAddress() {
        if (properties.getFrom() != null && !properties.getFrom().isBlank()) {
            return properties.getFrom().trim();
        }
        if (properties.getUsername() != null && !properties.getUsername().isBlank()) {
            return properties.getUsername().trim();
        }
        return null;
    }

    private JavaMailSenderImpl buildMailSender(NotificationMailProperties props) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(props.getHost());
        sender.setPort(props.getPort());
        sender.setUsername(props.getUsername());
        sender.setPassword(props.getPassword());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        Properties javaMailProps = sender.getJavaMailProperties();
        javaMailProps.put("mail.transport.protocol", "smtp");
        javaMailProps.put("mail.smtp.auth", props.getUsername() != null && !props.getUsername().isBlank());
        javaMailProps.put("mail.smtp.ssl.enable", String.valueOf(props.isSslEnabled()));
        javaMailProps.put("mail.smtp.starttls.enable", String.valueOf(props.isStarttlsEnabled()));
        javaMailProps.put("mail.smtp.starttls.required", String.valueOf(props.isStarttlsEnabled()));
        javaMailProps.put("mail.smtp.connectiontimeout", String.valueOf(props.getTimeoutMs()));
        javaMailProps.put("mail.smtp.timeout", String.valueOf(props.getTimeoutMs()));
        javaMailProps.put("mail.smtp.writetimeout", String.valueOf(props.getTimeoutMs()));
        return sender;
    }

    private static boolean containsControlLineBreak(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\r' || ch == '\n' || ch == '\0') {
                return true;
            }
        }
        return false;
    }
}
