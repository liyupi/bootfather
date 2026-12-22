package com.bootfather.module.aibridge.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.core.framework.security.SafeOutboundHttpFactory;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 外部 AI 平台桥接 HTTP 客户端构建、Anti-SSRF 守卫校验与端点地址归一化工具。
 */
final class BridgeHttpSupport {

    private BridgeHttpSupport() {
    }

    static boolean isMockEndpoint(String endpointUrl) {
        return endpointUrl != null && endpointUrl.trim().toLowerCase(Locale.ROOT).startsWith("mock://");
    }

    static URI validateOutboundUri(String targetUrl, OutboundUrlGuard guard, String platformLabel) {
        OutboundUrlGuard effective = guard == null ? OutboundUrlGuard.strictDefault() : guard;
        return effective.validateAndParse(targetUrl, platformLabel);
    }

    static String joinUrl(String endpointUrl, String path) {
        if (endpointUrl == null || endpointUrl.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "外部 AI 连接器 endpointUrl 不能为空");
        }
        String base = endpointUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String suffix = path.startsWith("/") ? path : "/" + path;
        return base + suffix;
    }

    static String postJson(String targetUrl, String apiKey, int timeoutSeconds, String jsonBody, String platformLabel) {
        return postJson(targetUrl, apiKey, timeoutSeconds, jsonBody, platformLabel, OutboundUrlGuard.strictDefault());
    }

    static String postJson(String targetUrl,
                           String apiKey,
                           int timeoutSeconds,
                           String jsonBody,
                           String platformLabel,
                           OutboundUrlGuard guard) {
        HttpRawResult result = postJsonRaw(targetUrl, apiKey, timeoutSeconds, jsonBody,
                MediaType.APPLICATION_JSON_VALUE, platformLabel, guard);
        if (result.statusCode() < 200 || result.statusCode() >= 300) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "调用外部 " + platformLabel + " 失败 [" + targetUrl + "] HTTP " + result.statusCode()
                            + ": " + scrubSecret(result.body(), apiKey));
        }
        if (result.body() == null || result.body().isBlank()) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    platformLabel + " 返回空响应体: " + targetUrl);
        }
        return result.body();
    }

    /**
     * 发起 GET 请求并返回原始 HTTP 状态码与响应体（供百炼 Managed Agent 环境查询与事件拉取使用）。
     */
    static HttpRawResult getRaw(String targetUrl,
                                String apiKey,
                                int timeoutSeconds,
                                String acceptHeader,
                                String platformLabel) {
        return getRaw(targetUrl, apiKey, timeoutSeconds, acceptHeader, platformLabel, OutboundUrlGuard.strictDefault());
    }

    static HttpRawResult getRaw(String targetUrl,
                                String apiKey,
                                int timeoutSeconds,
                                String acceptHeader,
                                String platformLabel,
                                OutboundUrlGuard guard) {
        URI safeUri = validateOutboundUri(targetUrl, guard, platformLabel);
        int safeTimeout = Math.min(180, Math.max(2, timeoutSeconds));
        ClientHttpRequestFactory factory = buildNoRedirectFactory(guard, platformLabel, safeTimeout);

        RestClient client = RestClient.builder()
                .requestFactory(factory)
                .build();

        try {
            RestClient.RequestHeadersSpec<?> spec = client.get()
                    .uri(safeUri)
                    .header(HttpHeaders.ACCEPT, acceptHeader == null || acceptHeader.isBlank()
                            ? MediaType.APPLICATION_JSON_VALUE : acceptHeader);
            if (apiKey != null && !apiKey.isBlank()) {
                String trimmedKey = apiKey.trim();
                String headerVal = trimmedKey.regionMatches(true, 0, "Bearer ", 0, 7)
                        ? trimmedKey : "Bearer " + trimmedKey;
                spec.header(HttpHeaders.AUTHORIZATION, headerVal);
            }
            var entity = spec.retrieve().toEntity(String.class);
            return new HttpRawResult(entity.getStatusCode().value(), entity.getBody() == null ? "" : entity.getBody());
        } catch (BootFatherException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            return new HttpRawResult(ex.getStatusCode().value(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "调用外部 " + platformLabel + " 失败 [" + targetUrl + "]: " + scrubSecret(ex.getMessage(), apiKey), ex);
        }
    }

    /**
     * 发起 POST JSON 并返回原始 HTTP 状态码与响应体（供 Dify Workflow / Chat / Agent 模式自动探测与 SSE 流式解析使用）。
     */
    static HttpRawResult postJsonRaw(String targetUrl,
                                     String apiKey,
                                     int timeoutSeconds,
                                     String jsonBody,
                                     String acceptHeader,
                                     String platformLabel) {
        return postJsonRaw(targetUrl, apiKey, timeoutSeconds, jsonBody, acceptHeader, platformLabel,
                OutboundUrlGuard.strictDefault());
    }

    static HttpRawResult postJsonRaw(String targetUrl,
                                     String apiKey,
                                     int timeoutSeconds,
                                     String jsonBody,
                                     String acceptHeader,
                                     String platformLabel,
                                     OutboundUrlGuard guard) {
        URI safeUri = validateOutboundUri(targetUrl, guard, platformLabel);
        int safeTimeout = Math.min(180, Math.max(2, timeoutSeconds));
        ClientHttpRequestFactory factory = buildNoRedirectFactory(guard, platformLabel, safeTimeout);

        RestClient client = RestClient.builder()
                .requestFactory(factory)
                .build();

        try {
            RestClient.RequestBodySpec spec = client.post()
                    .uri(safeUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.ACCEPT, acceptHeader == null || acceptHeader.isBlank()
                            ? MediaType.APPLICATION_JSON_VALUE : acceptHeader);
            if (apiKey != null && !apiKey.isBlank()) {
                String trimmedKey = apiKey.trim();
                String headerVal = trimmedKey.regionMatches(true, 0, "Bearer ", 0, 7)
                        ? trimmedKey : "Bearer " + trimmedKey;
                spec.header(HttpHeaders.AUTHORIZATION, headerVal);
            }
            var entity = spec.body(jsonBody).retrieve().toEntity(String.class);
            return new HttpRawResult(entity.getStatusCode().value(), entity.getBody() == null ? "" : entity.getBody());
        } catch (BootFatherException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            return new HttpRawResult(ex.getStatusCode().value(), ex.getResponseBodyAsString());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                    "调用外部 " + platformLabel + " 失败 [" + targetUrl + "]: " + scrubSecret(ex.getMessage(), apiKey), ex);
        }
    }

    private static final java.util.regex.Pattern SAFE_PATH_SEGMENT =
            java.util.regex.Pattern.compile("^[a-zA-Z0-9._:-]{1,128}$");

    private static ClientHttpRequestFactory buildNoRedirectFactory(
            OutboundUrlGuard guard, String platformLabel, int timeoutSeconds) {
        return SafeOutboundHttpFactory.createRequestFactory(
                guard, platformLabel, Duration.ofSeconds(timeoutSeconds));
    }

    /**
     * 幂等剥离用户在端点 URL 末尾误填的具体 API 子路径后缀，防止二次拼接导致 404。
     */
    static String stripKnownSuffix(String baseUrl, String... suffixes) {
        if (baseUrl == null) {
            return "";
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        for (String suffix : suffixes) {
            if (suffix != null && !suffix.isBlank() && lower.endsWith(suffix.toLowerCase(java.util.Locale.ROOT))) {
                return trimmed.substring(0, trimmed.length() - suffix.length());
            }
        }
        return trimmed;
    }

    /**
     * 校验将拼入上游 API URL 路径段的外部标识，阻断 {@code ../}、{@code ?}、{@code #} 等上游路径穿越注入。
     */
    static String validateSafePathSegment(String raw, String fieldLabel) {
        if (raw == null || raw.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, fieldLabel + " 不能为空");
        }
        String trimmed = raw.trim();
        if (".".equals(trimmed) || trimmed.contains("..") || !SAFE_PATH_SEGMENT.matcher(trimmed).matches()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    fieldLabel + " 包含非法路径字符: " + trimmed);
        }
        return trimmed;
    }

    /**
     * 剥离上游错误响应体或传输异常中可能回显的明文 API Key，杜绝密钥写入审计日志或回传给低权限调用方。
     */
    static String scrubSecret(String message, String apiKey) {
        if (message == null || message.isEmpty()) {
            return "";
        }
        if (apiKey == null || apiKey.isBlank()) {
            return message;
        }
        String trimmed = apiKey.trim();
        String scrubbed = message;
        if (trimmed.length() >= 4) {
            scrubbed = scrubbed.replace(trimmed, "****");
            if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
                String bare = trimmed.substring(7).trim();
                if (bare.length() >= 4) {
                    scrubbed = scrubbed.replace(bare, "****");
                }
            }
        }
        return scrubbed;
    }

    record HttpRawResult(int statusCode, String body) {
    }
}
