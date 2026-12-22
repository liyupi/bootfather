package com.bootfather.core.framework.security;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 统一出站 URL 安全守卫（Anti-SSRF Guard）。
 *
 * <p>所有接受租户或管理员动态配置外部 URL 的模块（MCP 远端、AI Bridge、企微/钉钉/飞书 Webhook、
 * 自定义模型网关、S3/OSS/COS Endpoint）在发起出站网络请求前均必须通过本守卫校验：
 * <ol>
 *   <li>仅允许 {@code http} / {@code https} 协议，禁止内嵌认证凭据（{@code user:pass@host}）；</li>
 *   <li>无条件阻断云厂商元数据地址（AWS/GCP/Azure {@code 169.254.169.254}、阿里云 {@code 100.100.100.200}、
 *       {@code fd00:ec2::254} 与全部 Link-Local 网段）；</li>
 *   <li>对目标主机进行真实 DNS 解析，校验全部解析 IP，阻断回环、RFC1918 私有网段、CGNAT 与多播地址，
 *       除非目标主机命中企业显式白名单 {@code bootfather.security.outbound.allowed-hosts}。</li>
 * </ol>
 */
public class OutboundUrlGuard {

    private final boolean allowPrivateNetwork;
    private final List<String> allowedHosts;

    /**
     * 基于配置属性构造出站 URL 守卫。
     *
     * @param properties 出站安全配置
     */
    public OutboundUrlGuard(OutboundUrlProperties properties) {
        this(
                properties != null && properties.isAllowPrivateNetwork(),
                properties != null ? properties.getAllowedHosts() : List.of()
        );
    }

    /**
     * 显式参数构造出站 URL 守卫。
     *
     * @param allowPrivateNetwork 是否允许访问私有/回环地址（元数据地址仍强制阻断）
     * @param allowedHosts        显式放行的主机白名单
     */
    public OutboundUrlGuard(boolean allowPrivateNetwork, Collection<String> allowedHosts) {
        this.allowPrivateNetwork = allowPrivateNetwork;
        List<String> normalized = new ArrayList<>();
        if (allowedHosts != null) {
            for (String item : allowedHosts) {
                if (item != null && !item.isBlank()) {
                    String norm = normalizeAllowedHost(item);
                    if (!norm.isEmpty()) {
                        normalized.add(norm);
                    }
                }
            }
        }
        this.allowedHosts = List.copyOf(normalized);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof OutboundUrlGuard that)) {
            return false;
        }
        return allowPrivateNetwork == that.allowPrivateNetwork
                && Objects.equals(allowedHosts, that.allowedHosts);
    }

    @Override
    public int hashCode() {
        return Objects.hash(allowPrivateNetwork, allowedHosts);
    }

    /**
     * 严格生产默认实例（拒绝全部私有网络、回环与云元数据地址）。
     *
     * @return 严格模式守卫实例
     */
    public static OutboundUrlGuard strictDefault() {
        return new OutboundUrlGuard(false, List.of());
    }

    /**
     * 仅供本地 WireMock/集成测试使用的回环放行实例（仍强制拦截云元数据与非法协议）。
     *
     * @return 放行回环测试实例
     */
    public static OutboundUrlGuard allowLoopbackForTests() {
        return new OutboundUrlGuard(false, List.of("127.0.0.1", "localhost", "::1"));
    }

    /**
     * 校验出站 URL 合法性与防 SSRF 安全性，并返回规范化后的 {@link URI}。
     *
     * @param rawUrl  原始 URL 字符串
     * @param purpose 场景说明（用于审计报错提示）
     * @return 通过安全检查的 URI
     */
    public URI validateAndParse(String rawUrl, String purpose) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, purpose + " URL 不能为空");
        }
        final URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, purpose + " URL 格式非法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new BootFatherException(
                    StandardErrorCode.BAD_REQUEST,
                    purpose + " 仅允许 http/https 协议，已拦截非法协议: " + scheme
            );
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isBlank()) {
            throw new BootFatherException(
                    StandardErrorCode.BAD_REQUEST,
                    purpose + " 禁止在 URL 中嵌入认证凭据"
            );
        }
        String rawHost = uri.getHost();
        if (rawHost == null || rawHost.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, purpose + " 缺少合法主机名");
        }
        String host = normalizeHost(rawHost);
        if (host.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, purpose + " 缺少合法主机名");
        }
        if (isExplicitMetadataHostname(host)) {
            throw new BootFatherException(
                    StandardErrorCode.AUTH_FORBIDDEN,
                    purpose + " 命中云元数据安全拦截策略，禁止访问: " + host
            );
        }

        boolean hostAllowlisted = isHostAllowlisted(host);
        InetAddress[] addresses = resolveAndValidate(host, purpose, hostAllowlisted);
        if (addresses.length == 0) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, purpose + " 未解析到有效 IP 地址");
        }
        return uri;
    }

    /**
     * 原子解析并校验目标主机的全部 IP 地址（供 OkHttp 自定义 {@code Dns} 等客户端在建立 TCP 连接前即时调用，
     * 彻底杜绝校验与建连分离导致的 DNS Rebinding TOCTOU 绕过）。
     *
     * @param rawHost 目标主机名或字面 IP
     * @param purpose 场景说明
     * @return 全部通过安全守卫的解析 IP 列表
     * @throws UnknownHostException 当 DNS 无法解析或触发安全策略阻断时抛出（附带清晰原因）
     */
    public List<InetAddress> resolveSafeAddresses(String rawHost, String purpose) throws UnknownHostException {
        if (rawHost == null || rawHost.isBlank()) {
            throw new UnknownHostException(purpose + " 缺少合法主机名");
        }
        String host = normalizeHost(rawHost);
        if (host.isEmpty()) {
            throw new UnknownHostException(purpose + " 缺少合法主机名");
        }
        if (isExplicitMetadataHostname(host)) {
            throw new UnknownHostException(purpose + " 命中云元数据安全拦截策略，禁止访问: " + host);
        }
        InetAddress[] addresses = InetAddress.getAllByName(host);
        if (addresses.length == 0) {
            throw new UnknownHostException(purpose + " 未解析到有效 IP 地址: " + host);
        }
        try {
            validateResolvedAddresses(host, addresses, purpose, isHostAllowlisted(host));
        } catch (BootFatherException ex) {
            UnknownHostException blocked = new UnknownHostException(ex.getMessage());
            blocked.initCause(ex);
            throw blocked;
        }
        return List.of(addresses);
    }

    /**
     * 校验已解析的 IP 地址集合是否满足出站 SSRF 防护策略。
     *
     * @param host      归一化小写主机名
     * @param addresses DNS 解析出的 IP 列表
     * @param purpose   场景说明
     */
    public void validateResolvedAddresses(String host, InetAddress[] addresses, String purpose) {
        String normalized = host == null ? "" : normalizeHost(host);
        if (isExplicitMetadataHostname(normalized)) {
            throw new BootFatherException(
                    StandardErrorCode.AUTH_FORBIDDEN,
                    purpose + " 命中云元数据安全拦截策略，禁止访问: " + normalized
            );
        }
        validateResolvedAddresses(normalized, addresses, purpose, isHostAllowlisted(normalized));
    }

    private InetAddress[] resolveAndValidate(String host, String purpose, boolean hostAllowlisted) {
        final InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            // 无法解析 DNS 时仅允许非字面内网主机名在纯离线单测场景失败闭环，生产明确拒绝
            throw new BootFatherException(
                    StandardErrorCode.BAD_REQUEST,
                    purpose + " 目标主机 DNS 解析失败或不可达: " + host
            );
        }
        if (addresses.length == 0) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, purpose + " 未解析到有效 IP 地址");
        }
        validateResolvedAddresses(host, addresses, purpose, hostAllowlisted);
        return addresses;
    }

    private void validateResolvedAddresses(String host,
                                           InetAddress[] addresses,
                                           String purpose,
                                           boolean hostAllowlisted) {
        for (InetAddress address : addresses) {
            if (isAlwaysBlockedAddress(address)) {
                throw new BootFatherException(
                        StandardErrorCode.AUTH_FORBIDDEN,
                        purpose + " 命中云元数据/链路本地地址禁区，禁止出站访问"
                );
            }
            if (!allowPrivateNetwork && !hostAllowlisted && isPrivateOrLoopbackAddress(address)) {
                throw new BootFatherException(
                        StandardErrorCode.AUTH_FORBIDDEN,
                        purpose + " 禁止访问内网私有地址或本机回环地址（如需对接自建内网服务请配置白名单）: " + host
                );
            }
        }
    }

    private boolean isHostAllowlisted(String host) {
        for (String rule : allowedHosts) {
            if (rule.equals(host)) {
                return true;
            }
            if (rule.startsWith("*.") && host.endsWith(rule.substring(1))
                    && host.length() > rule.length() - 1) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExplicitMetadataHostname(String host) {
        return "metadata.google.internal".equals(host)
                || "metadata.goog".equals(host)
                || "metadata".equals(host)
                || "instance-data".equals(host)
                || "169.254.169.254".equals(host)
                || "100.100.100.200".equals(host)
                || "fd00:ec2::254".equals(host);
    }

    /**
     * 即使开启内网放行也必须无条件阻断的地址：Link-Local（含 AWS/GCP/Azure 169.254.169.254）、
     * 阿里云元数据 100.100.100.200、AWS IPv6 元数据 fd00:ec2::254、多播与通配 0.0.0.0。
     */
    private static boolean isAlwaysBlockedAddress(InetAddress address) {
        if (address.isLinkLocalAddress() || address.isMulticastAddress() || address.isAnyLocalAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            return isAlwaysBlockedIpv4Bytes(bytes[0] & 0xFF, bytes[1] & 0xFF, bytes[2] & 0xFF, bytes[3] & 0xFF);
        } else if (address instanceof Inet6Address && bytes.length == 16) {
            // AWS IMDS IPv6 fd00:ec2::254
            if ((bytes[0] & 0xFF) == 0xFD && (bytes[1] & 0xFF) == 0x00
                    && (bytes[2] & 0xFF) == 0x0E && (bytes[3] & 0xFF) == 0xC2) {
                return true;
            }
            // IPv4-mapped (::ffff:0:0/96), SIIT IPv4-translated (::ffff:0:0:0/96), Well-Known NAT64 (64:ff9b::/96),
            // Local-Use NAT64 (64:ff9b:1::/48), or IPv4-compatible (::/96) IPv6 embedding IPv4 in bytes 12..15
            if (isIpv4EmbeddedInTailIpv6(bytes) || isLocalUseNat64Ipv6(bytes)) {
                if (isAlwaysBlockedIpv4Bytes(bytes[12] & 0xFF, bytes[13] & 0xFF, bytes[14] & 0xFF, bytes[15] & 0xFF)) {
                    return true;
                }
            }
            // RFC 3056 6to4 (2002::/16) embeds IPv4 in bytes 2..5
            if (is6to4Ipv6(bytes)) {
                if (isAlwaysBlockedIpv4Bytes(bytes[2] & 0xFF, bytes[3] & 0xFF, bytes[4] & 0xFF, bytes[5] & 0xFF)) {
                    return true;
                }
            }
            // RFC 4380 Teredo (2001:0000::/32) embeds server IPv4 in bytes 4..7 and XOR-inverted client IPv4 in 12..15
            if (isTeredoIpv6(bytes)) {
                if (isAlwaysBlockedIpv4Bytes(bytes[4] & 0xFF, bytes[5] & 0xFF, bytes[6] & 0xFF, bytes[7] & 0xFF)
                        || isAlwaysBlockedIpv4Bytes(
                                (bytes[12] ^ 0xFF) & 0xFF, (bytes[13] ^ 0xFF) & 0xFF,
                                (bytes[14] ^ 0xFF) & 0xFF, (bytes[15] ^ 0xFF) & 0xFF)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isAlwaysBlockedIpv4Bytes(int b0, int b1, int b2, int b3) {
        // 169.254.0.0/16 (Link-Local / Cloud Metadata)
        if (b0 == 169 && b1 == 254) {
            return true;
        }
        // 100.100.100.200 (Alibaba Cloud Metadata)
        if (b0 == 100 && b1 == 100 && b2 == 100 && b3 == 200) {
            return true;
        }
        // 0.0.0.0/8
        return b0 == 0;
    }

    private static boolean isPrivateOrLoopbackAddress(InetAddress address) {
        if (address.isLoopbackAddress() || address.isSiteLocalAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            return isPrivateIpv4Bytes(bytes[0] & 0xFF, bytes[1] & 0xFF);
        }
        if (address instanceof Inet6Address && bytes.length == 16) {
            int first = bytes[0] & 0xFF;
            // IPv6 Unique Local fc00::/7
            if ((first & 0xFE) == 0xFC) {
                return true;
            }
            // RFC 8215 Local-Use NAT64 prefix 64:ff9b:1::/48
            if (isLocalUseNat64Ipv6(bytes)) {
                return true;
            }
            if (isIpv4EmbeddedInTailIpv6(bytes)) {
                return isPrivateIpv4Bytes(bytes[12] & 0xFF, bytes[13] & 0xFF);
            }
            if (is6to4Ipv6(bytes)) {
                return isPrivateIpv4Bytes(bytes[2] & 0xFF, bytes[3] & 0xFF);
            }
            if (isTeredoIpv6(bytes)) {
                return isPrivateIpv4Bytes(bytes[4] & 0xFF, bytes[5] & 0xFF)
                        || isPrivateIpv4Bytes((bytes[12] ^ 0xFF) & 0xFF, (bytes[13] ^ 0xFF) & 0xFF);
            }
        }
        return false;
    }

    private static boolean isPrivateIpv4Bytes(int b0, int b1) {
        // 127.0.0.0/8 loopback
        if (b0 == 127) {
            return true;
        }
        // 10.0.0.0/8
        if (b0 == 10) {
            return true;
        }
        // 172.16.0.0/12
        if (b0 == 172 && b1 >= 16 && b1 <= 31) {
            return true;
        }
        // 192.168.0.0/16
        if (b0 == 192 && b1 == 168) {
            return true;
        }
        // 100.64.0.0/10 (Carrier-Grade NAT / Alibaba Cloud internal network)
        return b0 == 100 && b1 >= 64 && b1 <= 127;
    }

    private static boolean isIpv4EmbeddedInTailIpv6(byte[] bytes) {
        return isIpv4MappedIpv6(bytes)
                || isIpv4TranslatedIpv6(bytes)
                || isWellKnownNat64Ipv6(bytes)
                || isIpv4CompatibleIpv6(bytes);
    }

    private static boolean isIpv4MappedIpv6(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF;
    }

    /** RFC 2765 SIIT IPv4-translated prefix {@code ::ffff:0:0:0/96} embedding IPv4 in bytes 12..15. */
    private static boolean isIpv4TranslatedIpv6(byte[] bytes) {
        for (int i = 0; i < 8; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return (bytes[8] & 0xFF) == 0xFF && (bytes[9] & 0xFF) == 0xFF
                && bytes[10] == 0 && bytes[11] == 0;
    }

    /** RFC 3056 6to4 prefix {@code 2002::/16} embedding an IPv4 address in bytes 2..5. */
    private static boolean is6to4Ipv6(byte[] bytes) {
        return (bytes[0] & 0xFF) == 0x20 && (bytes[1] & 0xFF) == 0x02;
    }

    /** RFC 4380 Teredo prefix {@code 2001:0000::/32} embedding server/client IPv4 addresses. */
    private static boolean isTeredoIpv6(byte[] bytes) {
        return (bytes[0] & 0xFF) == 0x20 && (bytes[1] & 0xFF) == 0x01
                && bytes[2] == 0 && bytes[3] == 0;
    }

    /** RFC 6052 Well-Known NAT64 prefix {@code 64:ff9b::/96} embedding an IPv4 address in bytes 12..15. */
    private static boolean isWellKnownNat64Ipv6(byte[] bytes) {
        if ((bytes[0] & 0xFF) != 0x00 || (bytes[1] & 0xFF) != 0x64
                || (bytes[2] & 0xFF) != 0xFF || (bytes[3] & 0xFF) != 0x9B) {
            return false;
        }
        for (int i = 4; i < 12; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return true;
    }

    /** RFC 8215 Local-Use NAT64 prefix {@code 64:ff9b:1::/48}. */
    private static boolean isLocalUseNat64Ipv6(byte[] bytes) {
        return (bytes[0] & 0xFF) == 0x00 && (bytes[1] & 0xFF) == 0x64
                && (bytes[2] & 0xFF) == 0xFF && (bytes[3] & 0xFF) == 0x9B
                && (bytes[4] & 0xFF) == 0x00 && (bytes[5] & 0xFF) == 0x01;
    }

    /**
     * Deprecated IPv4-compatible IPv6 prefix {@code ::/96} embedding an IPv4 address in bytes 12..15.
     *
     * <p>WHY exclude {@code ::} and {@code ::1}: RFC 4291 reserves {@code ::} (unspecified) and
     * {@code ::1} (IPv6 loopback); treating {@code ::1} as {@code 0.0.0.1} would falsely classify
     * localhost as {@code 0.0.0.0/8} always-blocked even when {@code allowPrivateNetwork=true}.</p>
     */
    private static boolean isIpv4CompatibleIpv6(byte[] bytes) {
        for (int i = 0; i < 12; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        int b0 = bytes[12] & 0xFF;
        int b1 = bytes[13] & 0xFF;
        int b2 = bytes[14] & 0xFF;
        int b3 = bytes[15] & 0xFF;
        return !(b0 == 0 && b1 == 0 && b2 == 0 && b3 <= 1);
    }

    private static String normalizeHost(String rawHost) {
        String normalized = stripIpv6Brackets(rawHost.trim()).toLowerCase(Locale.ROOT);
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static String normalizeAllowedHost(String rawRule) {
        String trimmed = rawRule.trim();
        if (trimmed.startsWith("*.")) {
            String suffix = normalizeHost(trimmed.substring(2));
            return suffix.isEmpty() ? "" : "*." + suffix;
        }
        return normalizeHost(trimmed);
    }

    private static String stripIpv6Brackets(String host) {
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }
}
