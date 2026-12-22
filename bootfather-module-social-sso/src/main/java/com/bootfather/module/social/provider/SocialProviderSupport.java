package com.bootfather.module.social.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 社交 SSO 渠道 URL 编码、安全校验、HTTP 客户端构建与离线确定性身份标识派生工具。
 */
final class SocialProviderSupport {

    static final String SIM_CODE_PREFIX = "sim_code_";
    private static final HexFormat HEX = HexFormat.of();

    private SocialProviderSupport() {
    }

    static String urlEncode(String raw) {
        return URLEncoder.encode(raw == null ? "" : raw.trim(), StandardCharsets.UTF_8);
    }

    static String shortSha256(String namespace, String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update((namespace + ":" + (value == null ? "" : value.trim())).getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(md.digest()).substring(0, 16);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 digest unavailable", ex);
        }
    }

    static String resolveNickname(String fallbackNickname, String defaultPrefix, String token) {
        if (fallbackNickname != null && !fallbackNickname.isBlank()) {
            return fallbackNickname.trim();
        }
        return defaultPrefix + "-" + token.substring(0, 6);
    }

    /**
     * 当已配置真实 OAuth2 密钥时，严禁通过 {@code sim_code_*} 前缀绕过上游真实授权码校验。
     *
     * @param providerCode 渠道编码
     * @param authCode     待校验授权码
     */
    static void rejectSimCodeInLiveMode(String providerCode, String authCode) {
        if (authCode == null || authCode.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "OAuth2 授权码 authCode 不能为空");
        }
        if (authCode.trim().startsWith(SIM_CODE_PREFIX)) {
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED,
                    "渠道 [" + providerCode + "] 已配置真实 OAuth2 凭证，禁止使用仿真授权码 " + SIM_CODE_PREFIX + "*");
        }
    }

    /**
     * 校验当前是否允许退化至离线仿真模式（默认关闭以防生产环境未配置密钥时伪造登录）。
     *
     * @param providerCode    渠道编码
     * @param allowSimulation 配置开关
     */
    static void assertSimulationAllowed(String providerCode, boolean allowSimulation) {
        if (!allowSimulation) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN,
                    "渠道 [" + providerCode + "] 未配置真实 OAuth2 密钥且仿真登录已禁用（allow-simulation=false）");
        }
    }

    static RestClient buildRestClient(int timeoutSeconds) {
        int timeout = Math.min(30, Math.max(3, timeoutSeconds));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(java.net.HttpURLConnection connection, String httpMethod)
                    throws java.io.IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(Duration.ofSeconds(timeout));
        factory.setReadTimeout(Duration.ofSeconds(timeout));
        return RestClient.builder().requestFactory(factory).build();
    }

    static String stripTrailingSlash(String raw, String fallback) {
        String value = (raw == null || raw.isBlank()) ? fallback : raw.trim();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    /**
     * 脱敏上游 HTTP 异常摘要，严禁将携带 {@code secret}/{@code corpsecret}/{@code access_token} 的 URL 查询串暴露给调用方或日志。
     */
    static String sanitizeHttpErrorMessage(Exception ex) {
        if (ex instanceof org.springframework.web.client.RestClientResponseException rcre) {
            return "HTTP " + rcre.getStatusCode().value();
        }
        String raw = ex == null || ex.getMessage() == null ? "网络或协议异常" : ex.getMessage();
        String scrubbed = raw.replaceAll("\\?[^\\s\"'<>]*", "?[REDACTED]")
                .replaceAll("(?i)(secret|corpsecret|access_token)=[^&\\s\"'<>]+", "$1=[REDACTED]");
        return scrubbed.length() > 160 ? scrubbed.substring(0, 160) : scrubbed;
    }
}
