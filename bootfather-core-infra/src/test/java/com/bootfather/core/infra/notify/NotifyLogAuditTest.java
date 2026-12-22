package com.bootfather.core.infra.notify;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.infra.domain.InfraNotifyLogEntity;
import com.bootfather.core.infra.mapper.InfraNotifyLogMapper;
import com.bootfather.core.infra.service.InfraNotifyLogService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link AuditingNotificationChannelDecorator} 与 {@link InfraNotifyLogService} 外发通知审计落库单元测试。
 */
class NotifyLogAuditTest {

    @Test
    @DisplayName("Records sendEmail, sendSms, and SMTP failure executions into bf_infra_notify_log")
    @SuppressWarnings("unchecked")
    void recordsSuccessAndFailureIntoNotifyLog() {
        List<InfraNotifyLogEntity> saved = new ArrayList<>();
        AtomicLong seq = new AtomicLong(9000L);
        InfraNotifyLogMapper mapper = mock(InfraNotifyLogMapper.class);
        when(mapper.insert(any(InfraNotifyLogEntity.class))).thenAnswer(inv -> {
            InfraNotifyLogEntity entity = inv.getArgument(0);
            entity.setId(seq.incrementAndGet());
            saved.add(entity);
            return 1;
        });

        InfraNotifyLogService logService = new InfraNotifyLogService(mapper);
        ObjectProvider<InfraNotifyLogService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(logService);

        NotificationChannelSeam audited = new AuditingNotificationChannelDecorator(
                new LoggingFallbackNotificationProvider(), provider);

        // 1. sendEmail succeeds & strips HTML tags for digest
        NotificationChannelSeam.NotificationReceipt emailReceipt = audited.sendEmail(
                "ops@bootfather.com", "告警通知", "<h1>服务异常</h1><p>请立即核查</p>");
        assertThat(emailReceipt.delivered()).isTrue();
        assertThat(audited.providerCode()).isEqualTo("logging-fallback");

        // 2. sendSms succeeds & records only template keys (never OTP code value)
        NotificationChannelSeam.NotificationReceipt smsReceipt = audited.sendSms(
                "13800138000", "LOGIN_OTP", Map.of("code", "654321", "ttl", "5"));
        assertThat(smsReceipt.delivered()).isTrue();

        // 3. Failed delivery still records FAILED audit row and rethrows original exception
        NotificationChannelSeam failingDelegate = mock(NotificationChannelSeam.class);
        when(failingDelegate.providerCode()).thenReturn("smtp-mail");
        when(failingDelegate.sendEmail(any(), any(), any())).thenThrow(
                new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "SMTP 535 Authentication failed"));
        NotificationChannelSeam auditedFail = new AuditingNotificationChannelDecorator(failingDelegate, provider);

        assertThatThrownBy(() -> auditedFail.sendEmail("bad@bootfather.com", "测试", "<p>fail</p>"))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("535");

        assertThat(saved).hasSize(3);
        assertThat(saved.get(0).getChannelType()).isEqualTo("EMAIL");
        assertThat(saved.get(0).getSendStatus()).isEqualTo("SUCCESS");
        assertThat(saved.get(0).getContentDigest()).isEqualTo("服务异常 请立即核查");
        assertThat(saved.get(1).getChannelType()).isEqualTo("SMS");
        assertThat(saved.get(1).getContentDigest()).contains("LOGIN_OTP").doesNotContain("654321");
        assertThat(saved.get(2).getSendStatus()).isEqualTo("FAILED");
        assertThat(saved.get(2).getProviderCode()).isEqualTo("smtp-mail");
        assertThat(saved.get(2).getErrorMessage()).contains("535");

        // 4. pageLogs maps stored entities cleanly
        Page<InfraNotifyLogEntity> mockPage = new Page<>(1, 20, saved.size());
        mockPage.setRecords(saved);
        when(mapper.selectPage(any(Page.class), any())).thenReturn(mockPage);

        PageResult<InfraNotifyLogService.NotifyLogSummary> paged =
                logService.pageLogs(new PageQuery(), "EMAIL", "SUCCESS");
        assertThat(paged.total()).isEqualTo(3L);
        assertThat(paged.items()).hasSize(3);
    }
}
