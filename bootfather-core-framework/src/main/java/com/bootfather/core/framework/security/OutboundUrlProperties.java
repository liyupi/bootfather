package com.bootfather.core.framework.security;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 出站 HTTP 连接器 SSRF 防护配置（MCP 远端、AI 模型端点、Dify/RAGFlow Bridge、企微/钉钉机器人与对象存储）。
 *
 * <p>生产默认严格阻断回环、内网私有网段与云厂商元数据地址；若企业需对接内网自建 Ollama / MinIO / Dify，
 * 必须通过 {@code allowed-hosts} 显式白名单放行特定主机（云元数据地址与非 http/https 协议永不放行）。</p>
 */
@ConfigurationProperties(prefix = "bootfather.security.outbound")
public class OutboundUrlProperties {

    /**
     * 是否允许访问内网私有 IP 与回环地址（默认 false，严禁在公网多租户 SaaS 中开启）。
     */
    private boolean allowPrivateNetwork = false;

    /**
     * 显式放行的内网主机白名单（支持精确主机名/IP 或 {@code *.corp.internal} 后缀匹配）。
     */
    private List<String> allowedHosts = new ArrayList<>();

    public boolean isAllowPrivateNetwork() {
        return allowPrivateNetwork;
    }

    public void setAllowPrivateNetwork(boolean allowPrivateNetwork) {
        this.allowPrivateNetwork = allowPrivateNetwork;
    }

    public List<String> getAllowedHosts() {
        return allowedHosts;
    }

    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts == null ? new ArrayList<>() : new ArrayList<>(allowedHosts);
    }
}
