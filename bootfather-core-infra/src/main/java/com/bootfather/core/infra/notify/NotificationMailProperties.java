package com.bootfather.core.infra.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 真实 SMTP 邮件通道配置属性（默认 {@code enabled=false} 保持零静默外发，企业按需开启）。
 */
@ConfigurationProperties(prefix = "bootfather.notify.mail")
public class NotificationMailProperties {

    /** 是否启用真实 SMTP 邮件发送通道。 */
    private boolean enabled = false;

    /** SMTP 服务器主机地址（如 {@code smtp.exmail.qq.com} / {@code smtpdm.aliyun.com}）。 */
    private String host = "";

    /** SMTP 端口（SSL 通常为 465，STARTTLS 通常为 587）。 */
    private int port = 465;

    /** SMTP 登录账号。 */
    private String username = "";

    /** SMTP 登录口令或授权码（生产环境通过环境变量注入）。 */
    private String password = "";

    /** 发件人地址（留空时回退 {@code username}）。 */
    private String from = "";

    /** 是否启用 SSL 加密连接（端口 465 推荐开启）。 */
    private boolean sslEnabled = true;

    /** 是否启用 STARTTLS 升级加密（端口 587 推荐开启）。 */
    private boolean starttlsEnabled = false;

    /** 连接与读取超时时间（毫秒）。 */
    private int timeoutMs = 10000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getFrom() {
        return from;
    }

    public void setFrom(String from) {
        this.from = from;
    }

    public boolean isSslEnabled() {
        return sslEnabled;
    }

    public void setSslEnabled(boolean sslEnabled) {
        this.sslEnabled = sslEnabled;
    }

    public boolean isStarttlsEnabled() {
        return starttlsEnabled;
    }

    public void setStarttlsEnabled(boolean starttlsEnabled) {
        this.starttlsEnabled = starttlsEnabled;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }
}
