package com.bootfather.core.framework.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 遥测与隐私合规配置（零静默遥测铁律：默认永久关闭，绝不向外静默上报任何数据）。
 */
@ConfigurationProperties(prefix = "bootfather.telemetry")
public class TelemetryProperties {

    /** 默认严格关闭，严禁静默向任何外部服务器发送遥测数据。 */
    private boolean enabled = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        if (enabled) {
            throw new IllegalStateException(
                    "BootFather enforces Zero Telemetry by Default: outbound telemetry is disabled in Core.");
        }
        this.enabled = false;
    }
}
