package com.bootfather.core.auth.security;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 等保三级基础安全基线与路径防护配置属性。
 */
@ConfigurationProperties(prefix = "bootfather.security")
public class SecurityBaselineProperties {

    /** 连续登录失败触发账号锁定的最大次数。 */
    private int maxLoginFailures = 5;

    /** 触发暴力登录锁定的时长（分钟）。 */
    private int lockDurationMinutes = 15;

    /** 口令最小长度。 */
    private int passwordMinLength = 8;

    /** 是否强制要求同时包含大小写字母、数字与特殊字符。 */
    private boolean requireComplexPassword = true;

    /** 是否开启登录图形数学验证码（默认 false 便于开发与自动化测试，等保三级生产环境建议开启 true）。 */
    private boolean captchaEnabled = false;

    /** SM4 数据库敏感字段加密密钥（32 位十六进制，生产环境务必通过环境变量注入）。 */
    private String fieldSm4Key = "0123456789abcdef0123456789abcdef";

    /** 允许发起写请求的来源白名单（为空时仅允许同源或本机开发地址）。 */
    private List<String> allowedOrigins = new ArrayList<>(List.of(
            "http://localhost:5173",
            "http://127.0.0.1:5173",
            "http://localhost:8080",
            "http://127.0.0.1:8080"
    ));

    /** 是否对存在 Origin 请求头的写操作强制校验来源白名单。 */
    private boolean enforceOriginCheck = true;

    /** 是否信任反向代理透传的 X-Forwarded-For 请求头（默认 false，防客户端伪造 IP 绕过限流与审计）。 */
    private boolean trustForwardHeaders = false;

    /** 显式最小化公开白名单路径（其余所有 /api/v1/** 默认强制鉴权）。 */
    private List<String> publicPaths = new ArrayList<>(List.of(
            "/api/v1/public/**",
            "/api/v1/auth/login",
            "/api/v1/auth/captcha",
            "/api/v1/pay/webhooks/**",
            "/actuator/health",
            "/v3/api-docs/**",
            "/scalar/**",
            "/scalar",
            "/swagger-ui/**",
            "/swagger-ui.html"
    ));

    public int getMaxLoginFailures() {
        return maxLoginFailures;
    }

    public void setMaxLoginFailures(int maxLoginFailures) {
        this.maxLoginFailures = maxLoginFailures;
    }

    public int getLockDurationMinutes() {
        return lockDurationMinutes;
    }

    public void setLockDurationMinutes(int lockDurationMinutes) {
        this.lockDurationMinutes = lockDurationMinutes;
    }

    public int getPasswordMinLength() {
        return passwordMinLength;
    }

    public void setPasswordMinLength(int passwordMinLength) {
        this.passwordMinLength = passwordMinLength;
    }

    public boolean isRequireComplexPassword() {
        return requireComplexPassword;
    }

    public void setRequireComplexPassword(boolean requireComplexPassword) {
        this.requireComplexPassword = requireComplexPassword;
    }

    public boolean isCaptchaEnabled() {
        return captchaEnabled;
    }

    public void setCaptchaEnabled(boolean captchaEnabled) {
        this.captchaEnabled = captchaEnabled;
    }

    public String getFieldSm4Key() {
        return fieldSm4Key == null ? null : fieldSm4Key.trim();
    }

    public void setFieldSm4Key(String fieldSm4Key) {
        this.fieldSm4Key = fieldSm4Key == null ? null : fieldSm4Key.trim();
    }

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    public boolean isEnforceOriginCheck() {
        return enforceOriginCheck;
    }

    public void setEnforceOriginCheck(boolean enforceOriginCheck) {
        this.enforceOriginCheck = enforceOriginCheck;
    }

    public boolean isTrustForwardHeaders() {
        return trustForwardHeaders;
    }

    public void setTrustForwardHeaders(boolean trustForwardHeaders) {
        this.trustForwardHeaders = trustForwardHeaders;
    }

    public List<String> getPublicPaths() {
        return publicPaths;
    }

    public void setPublicPaths(List<String> publicPaths) {
        this.publicPaths = publicPaths;
    }
}
