package com.bootfather.core.auth.security;

import java.util.Arrays;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;

/**
 * 国密 SM4 默认密钥生产环境启动熔断守卫。
 *
 * <p>为何做强制启动校验：开发基线提供开箱默认 SM4 密钥以保证零配置快速启动；
 * 但若带入 {@code prod} 生产环境将导致敏感字段加密密钥可被公开推演。
 * 同时启动期校验密钥必须为精确 32 位十六进制字符串，避免错误挂载密钥在运行期才触发加解密崩溃。
 * 非生产环境打印醒目告警，生产 Profile 激活且仍为默认密钥时直接 Fail-Fast 阻断启动。</p>
 */
public class Sm4KeySecurityGuard implements SmartInitializingSingleton {

    /** 内置开发默认 SM4 密钥（严禁用于生产环境）。 */
    public static final String DEFAULT_DEV_SM4_KEY = "0123456789abcdef0123456789abcdef";

    private static final Pattern HEX_32_PATTERN = Pattern.compile("^[0-9a-fA-F]{32}$");
    private static final Logger log = LoggerFactory.getLogger(Sm4KeySecurityGuard.class);

    private final SecurityBaselineProperties properties;
    private final Environment environment;

    public Sm4KeySecurityGuard(SecurityBaselineProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @Override
    public void afterSingletonsInstantiated() {
        validateKey();
    }

    /**
     * 执行默认 SM4 密钥安全与格式检查（供自动装配与单元测试调用）。
     */
    public void validateKey() {
        String configuredKey = properties.getFieldSm4Key();
        boolean usingDefault = configuredKey == null
                || configuredKey.isBlank()
                || DEFAULT_DEV_SM4_KEY.equalsIgnoreCase(configuredKey.trim());
        if (!usingDefault) {
            String trimmed = configuredKey.trim();
            if (!HEX_32_PATTERN.matcher(trimmed).matches()) {
                throw new IllegalStateException(
                        "FATAL: Invalid bootfather.security.field-sm4-key format! "
                                + "SM4 key must be an exact 32-character hexadecimal string (128-bit).");
            }
            properties.setFieldSm4Key(trimmed);
            return;
        }
        boolean prodActive = environment != null && Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
        if (prodActive) {
            throw new IllegalStateException(
                    "FATAL: Refusing to start in prod profile with the default development SM4 key! "
                            + "Please override bootfather.security.field-sm4-key with a random 32-hex secret.");
        }
        log.warn("=====================================================================================");
        log.warn("[SECURITY WARN] bootfather.security.field-sm4-key is using the built-in dev default!");
        log.warn("Override it with a random 32-hex secret before deploying to staging/prod environments.");
        log.warn("=====================================================================================");
    }
}
