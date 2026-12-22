package com.bootfather.core.framework.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * BootFather Redis / Redisson 与多级缓存配置属性。
 */
@ConfigurationProperties(prefix = "bootfather.redis")
public class BootFatherRedisProperties {

    /** 是否启用 Redisson 分布式客户端（关闭时降级为本地 Caffeine + 本地锁）。 */
    private boolean enabled = false;

    /** Redis 单机连接地址（例如 {@code redis://127.0.0.1:16379}）。 */
    private String address = "redis://127.0.0.1:16379";

    /** Redis 认证密码（为空则不传密码）。 */
    private String password = "";

    /** Redis 逻辑库编号。 */
    private int database = 0;

    /** 连接超时毫秒数。 */
    private int connectTimeoutMs = 5000;

    /** 统一缓存与分布式锁命名空间前缀。 */
    private String keyPrefix = "bf";

    /** L1 本地缓存最大条目数。 */
    private long l1MaxEntries = 5000L;

    /** L1 本地缓存默认过期秒数。 */
    private long l1TtlSeconds = 60L;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public int getDatabase() {
        return database;
    }

    public void setDatabase(int database) {
        this.database = database;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public long getL1MaxEntries() {
        return l1MaxEntries;
    }

    public void setL1MaxEntries(long l1MaxEntries) {
        this.l1MaxEntries = l1MaxEntries;
    }

    public long getL1TtlSeconds() {
        return l1TtlSeconds;
    }

    public void setL1TtlSeconds(long l1TtlSeconds) {
        this.l1TtlSeconds = l1TtlSeconds;
    }
}
