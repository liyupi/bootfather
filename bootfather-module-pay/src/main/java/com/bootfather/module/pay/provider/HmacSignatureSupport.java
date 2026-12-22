package com.bootfather.module.pay.provider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 支付渠道 Webhook HMAC-SHA256 签名计算与常量时间验签工具（防时序侧信道攻击与重放攻击）。
 */
public final class HmacSignatureSupport {

    /** 默认回调时间戳重放窗口（±300 秒）。 */
    public static final long DEFAULT_REPLAY_WINDOW_SECONDS = 300L;

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final HexFormat HEX = HexFormat.of();

    private HmacSignatureSupport() {
    }

    /**
     * 计算指定明文载荷与密钥的 HMAC-SHA256 小写十六进制摘要。
     *
     * @param payload 待签名载荷
     * @param secret  验签密钥
     * @return 64 位小写十六进制签名串
     */
    public static String computeHmacSha256Hex(String payload, String secret) {
        if (payload == null || secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("Payload and secret must not be null or blank");
        }
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }

    /**
     * 使用常量时间比对校验纯十六进制或 {@code sha256=<hex>} 格式签名。
     *
     * @param payload   原始回调文本
     * @param signature 请求头签名
     * @param secret    渠道验签密钥
     * @return 验签通过返回 {@code true}
     */
    public static boolean verifyStandardHmac(String payload, String signature, String secret) {
        if (payload == null || signature == null || signature.isBlank() || secret == null || secret.isBlank()) {
            return false;
        }
        String normalizedSig = signature.trim().toLowerCase(Locale.ROOT);
        if (normalizedSig.startsWith("sha256=")) {
            normalizedSig = normalizedSig.substring("sha256=".length());
        }
        String expected = computeHmacSha256Hex(payload, secret);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                normalizedSig.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 校验 Unix 秒级时间戳是否位于允许的重放时间窗口内（默认 ±300 秒）。
     *
     * @param rawTimestamp    Unix 秒级时间戳字符串
     * @param maxDriftSeconds 允许的最大时间偏移秒数
     * @return 时间戳格式合法且处于窗口内返回 {@code true}
     */
    public static boolean isTimestampWithinWindow(String rawTimestamp, long maxDriftSeconds) {
        if (rawTimestamp == null || rawTimestamp.isBlank() || maxDriftSeconds < 0L) {
            return false;
        }
        try {
            long ts = Long.parseLong(rawTimestamp.trim());
            long now = Instant.now().getEpochSecond();
            return Math.abs(now - ts) <= maxDriftSeconds;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /**
     * 严格校验 Stripe 官方 {@code t=<timestamp>,v1=<hmac>} 签名并强制 ±300 秒防重放窗口（不接受无时间戳纯 HMAC）。
     *
     * @param payload   原始回调文本
     * @param signature Stripe-Signature 请求头值
     * @param secret    Stripe Webhook Signing Secret
     * @return 时间戳合法且任一 {@code v1} 摘要匹配时返回 {@code true}
     */
    public static boolean verifyStripeSignatureStrict(String payload, String signature, String secret) {
        if (payload == null || signature == null || signature.isBlank() || secret == null || secret.isBlank()) {
            return false;
        }
        String trimmed = signature.trim();
        if (!trimmed.contains("v1=") || !trimmed.contains("t=")) {
            return false;
        }
        String timestamp = null;
        List<String> v1Signatures = new ArrayList<>();
        for (String segment : trimmed.split(",")) {
            String pair = segment.trim();
            if (pair.startsWith("t=")) {
                timestamp = pair.substring(2).trim();
            } else if (pair.startsWith("v1=")) {
                String candidate = pair.substring(3).trim().toLowerCase(Locale.ROOT);
                if (!candidate.isBlank()) {
                    v1Signatures.add(candidate);
                }
            }
        }
        if (timestamp == null || timestamp.isBlank() || v1Signatures.isEmpty()) {
            return false;
        }
        if (!isTimestampWithinWindow(timestamp, DEFAULT_REPLAY_WINDOW_SECONDS)) {
            return false;
        }
        String signedPayload = timestamp + "." + payload;
        byte[] expectedBytes = computeHmacSha256Hex(signedPayload, secret).getBytes(StandardCharsets.UTF_8);
        for (String v1 : v1Signatures) {
            if (MessageDigest.isEqual(expectedBytes, v1.getBytes(StandardCharsets.UTF_8))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 校验 Stripe 风格 {@code t=<timestamp>,v1=<hmac>} 签名（含 ±300 秒防重放窗口；仿真模式同时兼容标准纯 HMAC-SHA256）。
     *
     * @param payload   原始回调文本
     * @param signature Stripe-Signature 或标准 HMAC 签名
     * @param secret    Stripe Webhook Signing Secret
     * @return 验签通过返回 {@code true}
     */
    public static boolean verifyStripeOrStandardHmac(String payload, String signature, String secret) {
        if (payload == null || signature == null || signature.isBlank() || secret == null || secret.isBlank()) {
            return false;
        }
        String trimmed = signature.trim();
        if (trimmed.contains("v1=") && trimmed.contains("t=")) {
            return verifyStripeSignatureStrict(payload, trimmed, secret);
        }
        return verifyStandardHmac(payload, trimmed, secret);
    }

    /**
     * 对订单号生成稳定短令牌（用于无商户密钥离线仿真收银台 URL/QR 确定性输出）。
     *
     * @param salt  渠道前缀
     * @param seed  订单号
     * @return 16 位十六进制短摘要
     */
    public static String deterministicShortToken(String salt, String seed) {
        String digest = computeHmacSha256Hex(seed == null ? "" : seed, salt);
        return digest.substring(0, 16);
    }
}
