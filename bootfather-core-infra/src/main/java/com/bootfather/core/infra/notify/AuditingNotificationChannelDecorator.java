package com.bootfather.core.infra.notify;

import com.bootfather.core.infra.service.InfraNotifyLogService;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;

/**
 * {@link NotificationChannelSeam} 透明审计装饰器：自动将每一次 {@code sendEmail} / {@code sendSms}
 * 的发送结果（含成功与异常失败）完整落库至 {@code bf_infra_notify_log}。
 */
public class AuditingNotificationChannelDecorator implements NotificationChannelSeam {

    private final NotificationChannelSeam delegate;
    private final ObjectProvider<InfraNotifyLogService> notifyLogServiceProvider;

    public AuditingNotificationChannelDecorator(NotificationChannelSeam delegate,
                                                ObjectProvider<InfraNotifyLogService> notifyLogServiceProvider) {
        this.delegate = delegate;
        this.notifyLogServiceProvider = notifyLogServiceProvider;
    }

    @Override
    public String providerCode() {
        return delegate.providerCode();
    }

    @Override
    public NotificationReceipt sendSms(String phone, String templateCode, Map<String, String> params) {
        String digest = formatSmsDigest(templateCode, params);
        try {
            NotificationReceipt receipt = delegate.sendSms(phone, templateCode, params);
            boolean delivered = receipt != null && receipt.delivered();
            String actualProvider = (receipt != null && receipt.providerCode() != null)
                    ? receipt.providerCode() : delegate.providerCode();
            record("SMS", phone, templateCode, digest, delivered, actualProvider,
                    delivered ? "" : "通道返回未投递状态");
            return receipt;
        } catch (RuntimeException ex) {
            record("SMS", phone, templateCode, digest, false, delegate.providerCode(), ex.getMessage());
            throw ex;
        }
    }

    @Override
    public NotificationReceipt sendEmail(String to, String subject, String htmlBody) {
        try {
            NotificationReceipt receipt = delegate.sendEmail(to, subject, htmlBody);
            boolean delivered = receipt != null && receipt.delivered();
            String actualProvider = (receipt != null && receipt.providerCode() != null)
                    ? receipt.providerCode() : delegate.providerCode();
            record("EMAIL", to, subject, htmlBody, delivered, actualProvider,
                    delivered ? "" : "通道返回未投递状态");
            return receipt;
        } catch (RuntimeException ex) {
            record("EMAIL", to, subject, htmlBody, false, delegate.providerCode(), ex.getMessage());
            throw ex;
        }
    }

    private void record(String channelType,
                        String recipient,
                        String subject,
                        String rawContent,
                        boolean success,
                        String providerCode,
                        String errorMessage) {
        InfraNotifyLogService service = notifyLogServiceProvider != null
                ? notifyLogServiceProvider.getIfAvailable() : null;
        if (service != null) {
            service.recordSendResult(channelType, recipient, subject, rawContent, success, providerCode, errorMessage);
        }
    }

    private String formatSmsDigest(String templateCode, Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return "template=" + (templateCode == null ? "" : templateCode);
        }
        // 仅记录模板键名避免短信验证码明文写入审计日志
        String keys = params.keySet().stream().sorted().collect(Collectors.joining(","));
        return "template=" + (templateCode == null ? "" : templateCode) + " keys=[" + keys + "]";
    }
}
