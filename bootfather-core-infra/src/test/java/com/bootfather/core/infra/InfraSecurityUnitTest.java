package com.bootfather.core.infra;

import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.infra.config.ObjectStorageProperties;
import com.bootfather.core.infra.notify.LoggingFallbackNotificationProvider;
import com.bootfather.core.infra.notify.NotificationChannelSeam;
import com.bootfather.core.infra.storage.LocalDiskStorageProvider;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 本地对象存储路径穿越防护与零外发通知缝隙单元测试。
 */
class InfraSecurityUnitTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("LocalDiskStorageProvider blocks path traversal and supports put/get/delete round-trip")
    void localDiskStorageGuardsPathTraversal() throws Exception {
        ObjectStorageProperties props = new ObjectStorageProperties();
        props.setLocalDir(tempDir.toString());
        LocalDiskStorageProvider provider = new LocalDiskStorageProvider(props);

        byte[] payload = "bootfather-clean-storage".getBytes(StandardCharsets.UTF_8);
        provider.putObject("files/2026/sample.txt", new ByteArrayInputStream(payload), "text/plain", payload.length);

        try (InputStream in = provider.getObject("files/2026/sample.txt")) {
            assertThat(in.readAllBytes()).isEqualTo(payload);
        }

        provider.deleteObject("files/2026/sample.txt");
        assertThatThrownBy(() -> provider.getObject("files/2026/sample.txt"))
                .isInstanceOf(BootFatherException.class);

        assertThatThrownBy(() -> provider.putObject("../escape.txt", new ByteArrayInputStream(payload), "text/plain", payload.length))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> provider.getObject("files/../../etc/passwd"))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> provider.getObject("/etc/passwd"))
                .isInstanceOf(BootFatherException.class);
    }

    @Test
    @DisplayName("LoggingFallbackNotificationProvider returns receipts locally without external network calls")
    void loggingNotificationFallbackWorks() {
        NotificationChannelSeam seam = new LoggingFallbackNotificationProvider();
        var sms = seam.sendSms("13800138000", "LOGIN_OTP", Map.of("code", "123456"));
        var mail = seam.sendEmail("dev@bootfather.com", "Stage 3 Notice", "<p>Hello</p>");

        assertThat(sms.delivered()).isTrue();
        assertThat(sms.providerCode()).isEqualTo("logging-fallback");
        assertThat(mail.delivered()).isTrue();
        assertThat(mail.channel()).isEqualTo("EMAIL");
    }
}
