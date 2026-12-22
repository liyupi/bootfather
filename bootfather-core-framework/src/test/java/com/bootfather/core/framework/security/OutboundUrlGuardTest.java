package com.bootfather.core.framework.security;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link OutboundUrlGuard} 统一出站防 SSRF 安全守卫单元测试。
 */
class OutboundUrlGuardTest {

    @Test
    @DisplayName("Strict default guard blocks cloud metadata, loopback, RFC1918 private IPs, file:// and embedded credentials")
    void strictDefaultBlocksSsrfVectors() {
        OutboundUrlGuard guard = OutboundUrlGuard.strictDefault();

        // Cloud metadata endpoints (AWS/GCP/Azure + Alibaba Cloud) -> 403 FORBIDDEN
        for (String url : List.of(
                "http://169.254.169.254/latest/meta-data/",
                "http://100.100.100.200/latest/meta-data/",
                "http://metadata.google.internal/computeMetadata/v1/",
                "http://127.0.0.1:8080/actuator",
                "http://10.0.0.1/internal",
                "http://172.16.0.10/admin",
                "http://192.168.1.1/config")) {
            assertThatThrownBy(() -> guard.validateAndParse(url, "SSRF测试"))
                    .as("Expected SSRF vector to be blocked: %s", url)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        }

        // Non-HTTP(S) schemes and embedded credentials -> 400 BAD_REQUEST
        for (String badUrl : List.of(
                "file:///etc/passwd",
                "gopher://127.0.0.1:6379/_INFO",
                "https://admin:secret@1.1.1.1/api",
                "")) {
            assertThatThrownBy(() -> guard.validateAndParse(badUrl, "协议校验"))
                    .as("Expected invalid URL to be rejected: %s", badUrl)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.BAD_REQUEST));
        }
    }

    @Test
    @DisplayName("Allows public HTTPS endpoints and explicitly allowlisted hosts while still blocking cloud metadata")
    void allowsPublicHttpsAndExplicitAllowlistButNeverMetadata() {
        OutboundUrlGuard strict = OutboundUrlGuard.strictDefault();
        URI publicUri = strict.validateAndParse("https://1.1.1.1/v1/chat", "公开网关");
        assertThat(publicUri.getHost()).isEqualTo("1.1.1.1");

        OutboundUrlProperties props = new OutboundUrlProperties();
        props.setAllowedHosts(List.of("127.0.0.1", "10.0.0.1"));
        OutboundUrlGuard allowlisted = new OutboundUrlGuard(props);
        assertThat(allowlisted.validateAndParse("http://127.0.0.1:9000", "自建MinIO").getHost())
                .isEqualTo("127.0.0.1");
        assertThat(allowlisted.validateAndParse("http://10.0.0.1:11434", "内网Ollama").getHost())
                .isEqualTo("10.0.0.1");

        // Even with allowPrivateNetwork=true, cloud metadata MUST remain unconditionally blocked
        OutboundUrlGuard privateEnabled = new OutboundUrlGuard(true, List.of("169.254.169.254", "100.100.100.200"));
        assertThatThrownBy(() -> privateEnabled.validateAndParse("http://169.254.169.254/latest/meta-data/", "元数据"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        assertThatThrownBy(() -> privateEnabled.validateAndParse("http://100.100.100.200/latest/meta-data/", "阿里云元数据"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
    }

    @Test
    @DisplayName("Blocks IPv6 NAT64 (64:ff9b::/96, 64:ff9b:1::/48) and IPv4-compatible (::/96) embedded metadata/private vectors")
    void blocksIpv6TransitionEmbeddedMetadataAndPrivateIps() {
        OutboundUrlGuard strict = OutboundUrlGuard.strictDefault();
        for (String url : List.of(
                "http://[64:ff9b::169.254.169.254]/latest/meta-data/",
                "http://[64:ff9b::100.100.100.200]/latest/meta-data/",
                "http://[64:ff9b::127.0.0.1]:8080/actuator",
                "http://[64:ff9b:1::10.0.0.1]/internal",
                "http://[::169.254.169.254]/latest/meta-data/",
                "http://[::127.0.0.1]:8080/actuator")) {
            assertThatThrownBy(() -> strict.validateAndParse(url, "IPv6过渡前缀SSRF测试"))
                    .as("Expected IPv6 transition SSRF vector to be blocked: %s", url)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        }

        // Even with allowPrivateNetwork=true, cloud metadata embedded in NAT64 / ::/96 MUST remain blocked,
        // while standard IPv6 loopback [::1] MUST remain allowed (not misclassified as 0.0.0.1)
        OutboundUrlGuard privateEnabled = new OutboundUrlGuard(true, List.of());
        assertThat(privateEnabled.validateAndParse("http://[::1]:8080/v1", "本地IPv6回环").getHost())
                .isEqualTo("[::1]");
        for (String metaUrl : List.of(
                "http://[64:ff9b::169.254.169.254]/latest/meta-data/",
                "http://[64:ff9b:1::169.254.169.254]/latest/meta-data/",
                "http://[64:ff9b:1::100.100.100.200]/latest/meta-data/",
                "http://[::169.254.169.254]/latest/meta-data/",
                "http://[::ffff:0:169.254.169.254]/latest/meta-data/",
                "http://[2002:a9fe:a9fe::1]/latest/meta-data/",
                "http://[2001:0:4136:e378:8000:63bf:5601:5601]/latest/meta-data/",
                "http://metadata.google.internal./latest/meta-data/")) {
            assertThatThrownBy(() -> privateEnabled.validateAndParse(metaUrl, "IPv6过渡元数据"))
                    .as("Expected cloud metadata URL to be unconditionally blocked: %s", metaUrl)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        }

        // Strict default must also block SIIT, 6to4, and Teredo loopback/private vectors
        for (String privateTransitionUrl : List.of(
                "http://[::ffff:0:127.0.0.1]:8080/actuator",
                "http://[2002:7f00:0001::1]:8080/actuator",
                "http://[2001:0:4136:e378:8000:63bf:80ff:fffe]/internal")) {
            assertThatThrownBy(() -> strict.validateAndParse(privateTransitionUrl, "IPv6过渡内网SSRF"))
                    .as("Expected transition private IPv6 URL to be blocked: %s", privateTransitionUrl)
                    .isInstanceOf(BootFatherException.class)
                    .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                            .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
        }

        // Bracketed IPv6 allowlist entries normalize cleanly and match URL host
        OutboundUrlGuard bracketedAllow = new OutboundUrlGuard(false, List.of("[::1]"));
        assertThat(bracketedAllow.validateAndParse("http://[::1]:8080/v1", "方括号IPv6白名单").getHost())
                .isEqualTo("[::1]");

        // Value equality on OutboundUrlGuard + SafeOutboundHttpFactory Dns enables OkHttp connection pool reuse
        okhttp3.OkHttpClient c1 = SafeOutboundHttpFactory.createStreamingOkHttpClient(
                OutboundUrlGuard.strictDefault(), "AI流式", java.time.Duration.ofSeconds(5), java.time.Duration.ofSeconds(10));
        okhttp3.OkHttpClient c2 = SafeOutboundHttpFactory.createStreamingOkHttpClient(
                OutboundUrlGuard.strictDefault(), "AI流式", java.time.Duration.ofSeconds(5), java.time.Duration.ofSeconds(10));
        assertThat(c1.dns()).isEqualTo(c2.dns());
        assertThat(c1.dns().hashCode()).isEqualTo(c2.dns().hashCode());
    }
}
