package com.bootfather.module.aibridge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 外部 AI 编排平台桥接插件配置属性（{@code bootfather.plugins.ai-bridge.*}）。
 */
@ConfigurationProperties(prefix = "bootfather.plugins.ai-bridge")
public class AiBridgePluginProperties {

    /** 是否启用外部 AI 编排平台桥接插件（默认开启，关闭后全量 Bean 与路由零残留卸载）。 */
    private boolean enabled = true;

    /** 调用外部 Dify / RAGFlow / 百炼接口的默认超时时间（秒）。 */
    private int defaultTimeoutSeconds = 30;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getDefaultTimeoutSeconds() {
        return defaultTimeoutSeconds;
    }

    public void setDefaultTimeoutSeconds(int defaultTimeoutSeconds) {
        this.defaultTimeoutSeconds = defaultTimeoutSeconds;
    }
}
