package com.bootfather.core.framework.seam;

import java.util.Optional;

/**
 * 运行时动态系统参数读取能力缝隙（解耦框架/安全认证与基础设施参数表）。
 *
 * <p>典型用途：允许管理员在控制台动态切换 {@code security.captcha.enabled} 等安全参数，
 * 无需重启服务即可全集群实时生效。</p>
 */
public interface RuntimeParamSeam {

    /**
     * 按参数键读取当前租户运行时参数值（优先命中 L1/L2 多级缓存）。
     *
     * @param paramKey 参数键（如 {@code security.captcha.enabled}）
     * @return 参数值（未配置时返回空）
     */
    Optional<String> findValue(String paramKey);

    /**
     * 读取布尔类型运行时参数，未配置或无法解析时回退至 {@code defaultValue}。
     *
     * @param paramKey     参数键
     * @param defaultValue 默认值
     * @return 生效布尔值
     */
    default boolean getBoolean(String paramKey, boolean defaultValue) {
        return findValue(paramKey)
                .map(String::trim)
                .filter(v -> !v.isEmpty())
                .map(v -> "true".equalsIgnoreCase(v) || "1".equals(v) || "yes".equalsIgnoreCase(v))
                .orElse(defaultValue);
    }
}
