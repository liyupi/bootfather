package com.bootfather.module.pay.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.module.pay.config.PayPluginProperties;
import com.bootfather.module.pay.domain.PayOrderEntity;
import com.bootfather.module.pay.seam.OrderSyncResult;
import com.bootfather.module.pay.seam.PaySessionResult;
import com.bootfather.module.pay.seam.PaymentChannelProvider;
import com.bootfather.module.pay.seam.RefundResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 微信支付 APIv3 渠道适配器（纯 JDK {@code WECHATPAY2-SHA256-RSA2048} 签名 + {@code AEAD_AES_256_GCM} 解密）。
 *
 * <p>遵循微信支付官方最新 APIv3 规范（含微信支付公钥模式 {@code PUB_KEY_ID_...}）：
 * <ul>
 *   <li>当配置 {@code wechatAppId + wechatMchId + wechatCertSerialNo + wechatPrivateKey} 后，
 *       直连 {@code POST /v3/pay/transactions/native} 获取真实扫码 {@code code_url}，并支持关单与原路退款；</li>
 *   <li>未配置商户私钥时，自动降级为确定性离线仿真模式以支持无商户号零成本联调与单元测试；</li>
 *   <li>零第三方重型 SDK 依赖，全部使用 JDK 标准 JCA/JCE 与 Spring {@link RestClient} 实现。</li>
 * </ul>
 * </p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.pay",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class WeChatPayChannelProvider implements PaymentChannelProvider {

    public static final String CHANNEL_CODE = "WECHAT_PAY";

    private static final String AUTH_SCHEMA = "WECHATPAY2-SHA256-RSA2048";
    private static final String NATIVE_PREPAY_PATH = "/v3/pay/transactions/native";
    private static final String REFUND_PATH = "/v3/refund/domestic/refunds";
    private static final ZoneId BEIJING_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter RFC3339_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private final PayPluginProperties properties;
    private final ObjectMapper objectMapper;

    public WeChatPayChannelProvider(PayPluginProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public WeChatPayChannelProvider(PayPluginProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String channelCode() {
        return CHANNEL_CODE;
    }

    @Override
    public PaySessionResult createPaySession(PayOrderEntity order) {
        if (!hasRealWeChatPayCredentials()) {
            String token = HmacSignatureSupport.deterministicShortToken("WECHAT_PAY", order.getOrderNo());
            String base = stripTrailingSlash(properties.getCheckoutBaseUrl(), "https://pay.bootfather.com/checkout");
            String checkoutUrl = base + "/wechat/" + order.getOrderNo();
            String qrCode = "weixin://wxpay/bizpayurl?pr=bf" + token;
            String prepayId = "wx_prepay_" + token;
            return new PaySessionResult(CHANNEL_CODE, order.getOrderNo(), checkoutUrl, qrCode, prepayId, true);
        }

        long amountCents = order.getAmountCents() == null || order.getAmountCents() <= 0L ? 1L : order.getAmountCents();
        String description = (order.getProductTitle() == null || order.getProductTitle().isBlank())
                ? "BootFather Order " + order.getOrderNo() : order.getProductTitle().trim();
        if (description.length() > 120) {
            description = description.substring(0, 120);
        }
        String notifyUrl = (properties.getWechatNotifyUrl() == null || properties.getWechatNotifyUrl().isBlank())
                ? "https://bootfather.com/api/v1/pay/webhooks/wechat"
                : properties.getWechatNotifyUrl().trim();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("appid", properties.getWechatAppId().trim());
        body.put("mchid", properties.getWechatMchId().trim());
        body.put("description", description);
        body.put("out_trade_no", order.getOrderNo());
        int expireMinutes = properties.getWechatOrderExpireMinutes();
        if (expireMinutes > 0) {
            body.put("time_expire", OffsetDateTime.now(BEIJING_ZONE)
                    .plusMinutes(expireMinutes).format(RFC3339_SECONDS));
        }
        body.put("notify_url", notifyUrl);
        body.put("amount", Map.of(
                "total", amountCents,
                "currency", (order.getCurrency() == null || order.getCurrency().isBlank())
                        ? "CNY" : order.getCurrency().trim()));

        String rawResponse = executeSignedPost(NATIVE_PREPAY_PATH, objectMapper.writeValueAsString(body));
        JsonNode root = objectMapper.readTree(rawResponse);
        String codeUrl = root.path("code_url").asString("");
        if (codeUrl.isBlank()) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "微信支付 APIv3 Native 预下单响应缺少 code_url: " + rawResponse);
        }
        return new PaySessionResult(CHANNEL_CODE, order.getOrderNo(), codeUrl, codeUrl, order.getOrderNo(), false);
    }

    /**
     * 调用微信支付 APIv3 关单接口（{@code POST /v3/pay/transactions/out-trade-no/{out_trade_no}/close}）。
     *
     * <p>注意：微信支付官方规定新下单通常需间隔一定时间后才允许关单；如尚未到可关单时间，可依赖下单时的
     * {@code time_expire} 自动失效。</p>
     *
     * @param outTradeNo 商户订单号
     * @return 关单成功返回 {@code true}
     */
    public boolean closeOrder(String outTradeNo) {
        if (!hasRealWeChatPayCredentials() || outTradeNo == null || outTradeNo.isBlank()) {
            return false;
        }
        String path = "/v3/pay/transactions/out-trade-no/" + outTradeNo.trim() + "/close";
        String body = objectMapper.writeValueAsString(Map.of("mchid", properties.getWechatMchId().trim()));
        executeSignedPost(path, body);
        return true;
    }

    @Override
    public boolean closeOrder(PayOrderEntity order) {
        return order != null && closeOrder(order.getOrderNo());
    }

    @Override
    public OrderSyncResult queryOrderStatus(PayOrderEntity order) {
        if (!hasRealWeChatPayCredentials() || order == null || order.getOrderNo() == null) {
            return PaymentChannelProvider.super.queryOrderStatus(order);
        }
        String path = "/v3/pay/transactions/out-trade-no/" + order.getOrderNo().trim()
                + "?mchid=" + properties.getWechatMchId().trim();
        String rawResponse = executeSignedGet(path);
        JsonNode root = objectMapper.readTree(rawResponse);
        String tradeState = root.path("trade_state").asString("NOTPAY");
        String transactionId = root.path("transaction_id").asString("");
        String mappedStatus = switch (tradeState) {
            case "SUCCESS" -> "PAID";
            case "REFUND" -> "REFUNDED";
            case "CLOSED", "REVOKED", "PAYERROR" -> "CLOSED";
            default -> "PENDING";
        };
        return new OrderSyncResult(
                CHANNEL_CODE,
                order.getOrderNo(),
                mappedStatus,
                transactionId,
                false,
                "微信支付 APIv3 主动查单状态: " + tradeState
        );
    }

    @Override
    public boolean verifyWebhookSignature(String payload, String signature, String secret) {
        // 安全铁律：一旦配置了真实微信支付公钥或商户 APIv3 凭证，无条件关闭 HMAC 降级通道，
        // 严防攻击者使用已知默认开发密钥伪造 Webhook 入账。
        boolean realMode = hasRealWeChatPublicKey() || hasRealWeChatPayCredentials();
        if (realMode) {
            String pubKeySpec = properties.getWechatPublicKey();
            if (pubKeySpec == null || pubKeySpec.isBlank()
                    || payload == null || signature == null || signature.isBlank()) {
                return false;
            }
            return verifyWeChatV3RsaSignature(payload, signature.trim(), resolveKeyMaterial(pubKeySpec));
        }
        if (!properties.isAllowDevWebhookHmac() || secret == null || secret.isBlank()) {
            return false;
        }
        return HmacSignatureSupport.verifyStandardHmac(payload, signature, secret);
    }

    @Override
    public RefundResult refund(PayOrderEntity order, String reason) {
        String safeReason = (reason == null || reason.isBlank()) ? "用户申请退款" : reason.trim();
        if (!hasRealWeChatPayCredentials()) {
            String token = HmacSignatureSupport.deterministicShortToken("WECHAT_REFUND", order.getOrderNo());
            String refundNo = "WXRF-" + token;
            return new RefundResult(CHANNEL_CODE, order.getOrderNo(), refundNo, true,
                    "微信支付原路退款已受理: " + safeReason);
        }
        // 生产真实凭据模式下严禁静默降级为模拟退款；若订单源自离线模拟支付则显式拒绝，否则统一以商户单号 out_trade_no 发起真网关退款
        if (order.getChannelTradeNo() != null
                && (order.getChannelTradeNo().startsWith("wx_prepay_")
                || order.getChannelTradeNo().startsWith("sim_"))) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "当前订单为离线模拟支付单，拒绝在微信支付真实凭据模式下发起模拟退款");
        }

        String outRefundNo = "WXRF" + order.getOrderNo();
        long amountCents = order.getAmountCents() == null || order.getAmountCents() <= 0L ? 1L : order.getAmountCents();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("out_trade_no", order.getOrderNo());
        body.put("out_refund_no", outRefundNo);
        body.put("reason", safeReason);
        String currency = (order.getCurrency() == null || order.getCurrency().isBlank())
                ? "CNY" : order.getCurrency().trim().toUpperCase(Locale.ROOT);
        body.put("amount", Map.of("refund", amountCents, "total", amountCents, "currency", currency));

        String rawResponse = executeSignedPost(REFUND_PATH, objectMapper.writeValueAsString(body));
        JsonNode root = objectMapper.readTree(rawResponse);
        String refundId = root.path("refund_id").asString(outRefundNo);
        return new RefundResult(CHANNEL_CODE, order.getOrderNo(), refundId, true,
                "微信支付 APIv3 原路退款已提交: " + safeReason);
    }

    /**
     * 构造符合微信支付 APIv3 规范的 {@code Authorization} 请求头（{@code WECHATPAY2-SHA256-RSA2048}）。
     *
     * @param method       HTTP 方法（GET / POST）
     * @param canonicalUrl 不含域名的请求路径及查询串（如 {@code /v3/pay/transactions/native}）
     * @param body         请求体 JSON 字符串（GET 时为空串）
     * @param mchId        直连商户号
     * @param serialNo     商户 API 证书序列号
     * @param privateKeyPem 商户 PKCS8 私钥内容
     * @param timestamp    Unix 秒级时间戳
     * @param nonceStr     随机串
     * @return 完整 {@code Authorization} 请求头值
     */
    public static String buildAuthorizationHeader(String method,
                                                  String canonicalUrl,
                                                  String body,
                                                  String mchId,
                                                  String serialNo,
                                                  String privateKeyPem,
                                                  long timestamp,
                                                  String nonceStr) {
        String signMessage = method.toUpperCase() + "\n"
                + canonicalUrl + "\n"
                + timestamp + "\n"
                + nonceStr + "\n"
                + (body == null ? "" : body) + "\n";
        String signature = signSha256WithRsa(signMessage, privateKeyPem);
        return AUTH_SCHEMA
                + " mchid=\"" + mchId + "\","
                + "nonce_str=\"" + nonceStr + "\","
                + "timestamp=\"" + timestamp + "\","
                + "serial_no=\"" + serialNo + "\","
                + "signature=\"" + signature + "\"";
    }

    /**
     * 解密微信支付 APIv3 Webhook 回调中的 {@code resource} 密文（{@code AEAD_AES_256_GCM}）。
     *
     * @param associatedData 附加认证数据（AAD，对应 {@code resource.associated_data}）
     * @param nonce          12 字节随机串（对应 {@code resource.nonce}）
     * @param ciphertextB64  Base64 密文（对应 {@code resource.ciphertext}）
     * @param apiV3Key       32 字节 APIv3 密钥
     * @return 解密后的明文 JSON 字符串
     */
    public static String decryptWebhookResource(String associatedData,
                                                String nonce,
                                                String ciphertextB64,
                                                String apiV3Key) {
        if (apiV3Key == null || apiV3Key.getBytes(StandardCharsets.UTF_8).length != 32) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "微信支付 APIv3 密钥长度必须为 32 字节");
        }
        try {
            SecretKeySpec keySpec = new SecretKeySpec(apiV3Key.getBytes(StandardCharsets.UTF_8), "AES");
            GCMParameterSpec gcmSpec = new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec);
            if (associatedData != null && !associatedData.isEmpty()) {
                cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            }
            byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(ciphertextB64));
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "微信支付 APIv3 回调密文 AEAD_AES_256_GCM 解密失败: " + ex.getMessage(), ex);
        }
    }

    static boolean verifyWeChatV3RsaSignature(String payload, String signatureHeader, String publicKeyPem) {
        String timestamp = "";
        String nonce = "";
        String sigB64 = "";
        if (signatureHeader.contains("signature=")) {
            for (String part : signatureHeader.split(",")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length != 2) {
                    continue;
                }
                switch (kv[0].trim()) {
                    case "timestamp" -> timestamp = kv[1].trim();
                    case "nonce" -> nonce = kv[1].trim();
                    case "signature" -> sigB64 = kv[1].trim();
                    default -> {
                    }
                }
            }
        } else {
            sigB64 = signatureHeader;
        }
        if (sigB64.isBlank() || timestamp.isBlank() || nonce.isBlank()) {
            // 微信支付 APIv3 回调必须携带 Wechatpay-Timestamp 与 Wechatpay-Nonce，防止省略头绕过防重放校验
            return false;
        }
        // 强制校验 Wechatpay-Timestamp 处于 ±300 秒防重放时间窗内
        if (!HmacSignatureSupport.isTimestampWithinWindow(
                timestamp, HmacSignatureSupport.DEFAULT_REPLAY_WINDOW_SECONDS)) {
            return false;
        }
        String message = timestamp + "\n" + nonce + "\n" + payload + "\n";
        try {
            byte[] keyBytes = Base64.getDecoder().decode(stripPemHeaders(publicKeyPem));
            PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(keyBytes));
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update(message.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(sigB64));
        } catch (Exception ex) {
            return false;
        }
    }

    private String executeSignedPost(String path, String jsonBody) {
        long timestamp = System.currentTimeMillis() / 1000L;
        String nonceStr = randomNonce();
        String privateKeyPem = resolveKeyMaterial(properties.getWechatPrivateKey());
        String authHeader = buildAuthorizationHeader(
                "POST",
                path,
                jsonBody,
                properties.getWechatMchId().trim(),
                properties.getWechatCertSerialNo().trim(),
                privateKeyPem,
                timestamp,
                nonceStr);

        String baseUrl = stripTrailingSlash(properties.getWechatApiBaseUrl(), "https://api.mch.weixin.qq.com");

        int timeout = Math.min(60, Math.max(3, properties.getHttpTimeoutSeconds()));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(timeout));
        factory.setReadTimeout(Duration.ofSeconds(timeout));

        try {
            RestClient.RequestBodySpec spec = RestClient.builder()
                    .requestFactory(factory)
                    .build()
                    .post()
                    .uri(baseUrl + path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .header(HttpHeaders.AUTHORIZATION, authHeader)
                    .header(HttpHeaders.USER_AGENT, "BootFather-Pay/1.0");
            if (properties.getWechatPublicKeyId() != null && !properties.getWechatPublicKeyId().isBlank()) {
                spec.header("Wechatpay-Serial", properties.getWechatPublicKeyId().trim());
            }
            var entity = spec.body(jsonBody).retrieve().toEntity(String.class);
            return entity.getBody() == null ? "" : entity.getBody();
        } catch (RestClientResponseException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用微信支付 APIv3 失败 [" + path + "] HTTP " + ex.getStatusCode().value()
                            + ": " + ex.getResponseBodyAsString(), ex);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用微信支付 APIv3 失败 [" + path + "]: " + ex.getMessage(), ex);
        }
    }

    private String executeSignedGet(String path) {
        long timestamp = System.currentTimeMillis() / 1000L;
        String nonceStr = randomNonce();
        String privateKeyPem = resolveKeyMaterial(properties.getWechatPrivateKey());
        String authHeader = buildAuthorizationHeader(
                "GET",
                path,
                "",
                properties.getWechatMchId().trim(),
                properties.getWechatCertSerialNo().trim(),
                privateKeyPem,
                timestamp,
                nonceStr);

        String baseUrl = stripTrailingSlash(properties.getWechatApiBaseUrl(), "https://api.mch.weixin.qq.com");
        int timeout = Math.min(60, Math.max(3, properties.getHttpTimeoutSeconds()));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(timeout));
        factory.setReadTimeout(Duration.ofSeconds(timeout));

        try {
            RestClient.RequestHeadersSpec<?> spec = RestClient.builder()
                    .requestFactory(factory)
                    .build()
                    .get()
                    .uri(baseUrl + path)
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .header(HttpHeaders.AUTHORIZATION, authHeader)
                    .header(HttpHeaders.USER_AGENT, "BootFather-Pay/1.0");
            if (properties.getWechatPublicKeyId() != null && !properties.getWechatPublicKeyId().isBlank()) {
                spec.header("Wechatpay-Serial", properties.getWechatPublicKeyId().trim());
            }
            String body = spec.retrieve().body(String.class);
            return body == null ? "" : body;
        } catch (RestClientResponseException ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用微信支付 APIv3 查单失败 [" + path + "] HTTP " + ex.getStatusCode().value()
                            + ": " + ex.getResponseBodyAsString(), ex);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用微信支付 APIv3 查单失败 [" + path + "]: " + ex.getMessage(), ex);
        }
    }

    private static String signSha256WithRsa(String message, String rawPrivateKey) {
        try {
            byte[] keyBytes = Base64.getDecoder().decode(stripPemHeaders(rawPrivateKey));
            PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(message.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "微信支付 APIv3 RSA2 签名失败，请核查商户 PKCS8 私钥: " + ex.getMessage(), ex);
        }
    }

    private static String resolveKeyMaterial(String rawOrFileRef) {
        String trimmed = rawOrFileRef == null ? "" : rawOrFileRef.trim();
        if (trimmed.startsWith("file:")) {
            Path filePath = Path.of(trimmed.substring(5).trim());
            try {
                return Files.readString(filePath, StandardCharsets.UTF_8);
            } catch (Exception ex) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                        "无法读取微信支付密钥文件: " + filePath, ex);
            }
        }
        return trimmed;
    }

    private static String stripPemHeaders(String key) {
        return key.replaceAll("-----BEGIN [A-Z0-9 ]+-----", "")
                .replaceAll("-----END [A-Z0-9 ]+-----", "")
                .replaceAll("\\s+", "");
    }

    private static String randomNonce() {
        byte[] bytes = new byte[16];
        SECURE_RANDOM.nextBytes(bytes);
        return HEX.formatHex(bytes);
    }

    private boolean hasRealWeChatPublicKey() {
        return properties.getWechatPublicKey() != null && !properties.getWechatPublicKey().isBlank();
    }

    private boolean hasRealWeChatPayCredentials() {
        return properties.getWechatAppId() != null && !properties.getWechatAppId().isBlank()
                && properties.getWechatMchId() != null && !properties.getWechatMchId().isBlank()
                && properties.getWechatCertSerialNo() != null && !properties.getWechatCertSerialNo().isBlank()
                && properties.getWechatPrivateKey() != null && !properties.getWechatPrivateKey().isBlank();
    }

    private String stripTrailingSlash(String url, String fallbackUrl) {
        String value = (url == null || url.isBlank()) ? fallbackUrl : url.trim();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
