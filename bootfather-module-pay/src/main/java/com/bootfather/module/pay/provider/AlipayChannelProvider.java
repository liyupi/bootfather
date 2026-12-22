package com.bootfather.module.pay.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.module.pay.config.PayPluginProperties;
import com.bootfather.module.pay.domain.PayOrderEntity;
import com.bootfather.module.pay.seam.OrderSyncResult;
import com.bootfather.module.pay.seam.PaySessionResult;
import com.bootfather.module.pay.seam.PaymentChannelProvider;
import com.bootfather.module.pay.seam.RefundResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 支付宝渠道适配器（纯 JDK RSA2 签名调用真实支付宝开放平台/沙箱 {@code alipay.trade.precreate}，未配密钥时优雅降级离线仿真）。
 *
 * <p>采用纯 JDK {@code SHA256withRSA} + {@link RestClient} 直连，零第三方重型 SDK 依赖冲突，同时完整支持沙箱与生产网关。</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.pay",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class AlipayChannelProvider implements PaymentChannelProvider {

    public static final String CHANNEL_CODE = "ALIPAY";

    private static final DateTimeFormatter ALIPAY_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final PayPluginProperties properties;
    private final ObjectMapper objectMapper;

    public AlipayChannelProvider(PayPluginProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public AlipayChannelProvider(PayPluginProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String channelCode() {
        return CHANNEL_CODE;
    }

    @Override
    public PaySessionResult createPaySession(PayOrderEntity order) {
        if (!hasRealAlipayCredentials()) {
            String token = HmacSignatureSupport.deterministicShortToken("ALIPAY", order.getOrderNo());
            String base = stripTrailingSlash(properties.getCheckoutBaseUrl());
            String checkoutUrl = base + "/alipay/" + order.getOrderNo();
            String qrCode = "https://qr.alipay.com/bf_" + token;
            String prepayId = "ali_trade_" + token;
            return new PaySessionResult(CHANNEL_CODE, order.getOrderNo(), checkoutUrl, qrCode, prepayId, true);
        }

        Map<String, Object> bizContent = new LinkedHashMap<>();
        bizContent.put("out_trade_no", order.getOrderNo());
        bizContent.put("total_amount", formatYuanAmount(order.getAmountCents()));
        bizContent.put("subject", order.getProductTitle() == null || order.getProductTitle().isBlank()
                ? "BootFather Order " + order.getOrderNo() : order.getProductTitle().trim());

        JsonNode respNode = callAlipayGateway("alipay.trade.precreate", bizContent)
                .path("alipay_trade_precreate_response");
        String code = respNode.path("code").asString("");
        if (!"10000".equals(code)) {
            String subMsg = respNode.path("sub_msg").asString(respNode.path("msg").asString("未知错误"));
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "支付宝预下单失败 [" + code + "]: " + subMsg);
        }

        String qrCode = respNode.path("qr_code").asString("");
        String outTradeNo = respNode.path("out_trade_no").asString(order.getOrderNo());
        return new PaySessionResult(CHANNEL_CODE, order.getOrderNo(), qrCode, qrCode, outTradeNo, false);
    }

    @Override
    public boolean verifyWebhookSignature(String payload, String signature, String secret) {
        // 安全铁律：配置真实支付宝公钥或开放平台凭证后，无条件禁用 HMAC 降级，仅认 RSA2 验签。
        boolean realMode = hasRealAlipayPublicKey() || hasRealAlipayCredentials();
        if (realMode) {
            String alipayPublicKey = properties.getAlipayPublicKey();
            if (alipayPublicKey == null || alipayPublicKey.isBlank()
                    || payload == null || signature == null || signature.isBlank()) {
                return false;
            }
            return verifyRsa2Signature(payload, signature.trim(), alipayPublicKey);
        }
        if (!properties.isAllowDevWebhookHmac() || secret == null || secret.isBlank()) {
            return false;
        }
        return HmacSignatureSupport.verifyStandardHmac(payload, signature, secret);
    }

    @Override
    public RefundResult refund(PayOrderEntity order, String reason) {
        String safeReason = (reason == null || reason.isBlank()) ? "用户申请退款" : reason.trim();
        boolean liveMode = hasRealAlipayCredentials();
        if (!liveMode) {
            String token = HmacSignatureSupport.deterministicShortToken("ALIPAY_REFUND", order.getOrderNo());
            String refundNo = "ALIRF-" + token;
            return new RefundResult(CHANNEL_CODE, order.getOrderNo(), refundNo, true,
                    "支付宝原路退款已受理: " + safeReason);
        }
        if (order.getChannelTradeNo() == null
                || order.getChannelTradeNo().isBlank()
                || order.getChannelTradeNo().startsWith("ali_trade_")
                || order.getChannelTradeNo().startsWith("sim_")) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "生产支付宝模式下缺少真实支付宝交易号，禁止模拟退款: " + order.getOrderNo());
        }

        Map<String, Object> bizContent = new LinkedHashMap<>();
        bizContent.put("out_trade_no", order.getOrderNo());
        bizContent.put("refund_amount", formatYuanAmount(order.getAmountCents()));
        bizContent.put("refund_reason", safeReason);
        JsonNode respNode = callAlipayGateway("alipay.trade.refund", bizContent)
                .path("alipay_trade_refund_response");
        String code = respNode.path("code").asString("");
        if (!"10000".equals(code)) {
            String subMsg = respNode.path("sub_msg").asString(respNode.path("msg").asString("退款失败"));
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "支付宝退款失败 [" + code + "]: " + subMsg);
        }
        String tradeNo = respNode.path("trade_no").asString("ALIRF-" + order.getOrderNo());
        return new RefundResult(CHANNEL_CODE, order.getOrderNo(), tradeNo, true,
                "支付宝原路退款成功: " + safeReason);
    }

    @Override
    public boolean closeOrder(PayOrderEntity order) {
        if (!hasRealAlipayCredentials() || order == null || order.getOrderNo() == null) {
            return false;
        }
        Map<String, Object> bizContent = new LinkedHashMap<>();
        bizContent.put("out_trade_no", order.getOrderNo());
        JsonNode respNode = callAlipayGateway("alipay.trade.close", bizContent)
                .path("alipay_trade_close_response");
        return "10000".equals(respNode.path("code").asString(""));
    }

    @Override
    public OrderSyncResult queryOrderStatus(PayOrderEntity order) {
        if (!hasRealAlipayCredentials() || order == null || order.getOrderNo() == null) {
            return PaymentChannelProvider.super.queryOrderStatus(order);
        }
        Map<String, Object> bizContent = new LinkedHashMap<>();
        bizContent.put("out_trade_no", order.getOrderNo());
        JsonNode respNode = callAlipayGateway("alipay.trade.query", bizContent)
                .path("alipay_trade_query_response");
        String code = respNode.path("code").asString("");
        if (!"10000".equals(code)) {
            return new OrderSyncResult(CHANNEL_CODE, order.getOrderNo(), order.getStatus(),
                    order.getChannelTradeNo() == null ? "" : order.getChannelTradeNo(),
                    false, "支付宝查单返回非成功码: " + code);
        }
        String tradeStatus = respNode.path("trade_status").asString("WAIT_BUYER_PAY");
        String tradeNo = respNode.path("trade_no").asString("");
        String mappedStatus = switch (tradeStatus) {
            case "TRADE_SUCCESS", "TRADE_FINISHED" -> "PAID";
            case "TRADE_CLOSED" -> "CLOSED";
            default -> "PENDING";
        };
        return new OrderSyncResult(CHANNEL_CODE, order.getOrderNo(), mappedStatus, tradeNo,
                false, "支付宝主动查单状态: " + tradeStatus);
    }

    private JsonNode callAlipayGateway(String method, Map<String, Object> bizContent) {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", properties.getAlipayAppId().trim());
        params.put("method", method);
        params.put("format", "JSON");
        params.put("charset", "utf-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(ALIPAY_TIME_FORMAT));
        params.put("version", "1.0");
        if (properties.getAlipayNotifyUrl() != null && !properties.getAlipayNotifyUrl().isBlank()) {
            params.put("notify_url", properties.getAlipayNotifyUrl().trim());
        }
        params.put("biz_content", objectMapper.writeValueAsString(bizContent));

        String signPayload = buildCanonicalSignContent(params);
        params.put("sign", signRsa2(signPayload, properties.getAlipayPrivateKey()));

        StringBuilder formBody = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!formBody.isEmpty()) {
                formBody.append('&');
            }
            formBody.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }

        int timeout = Math.min(60, Math.max(3, properties.getHttpTimeoutSeconds()));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(timeout));
        factory.setReadTimeout(Duration.ofSeconds(timeout));

        String gatewayUrl = (properties.getAlipayGatewayUrl() == null || properties.getAlipayGatewayUrl().isBlank())
                ? "https://openapi.alipay.com/gateway.do" : properties.getAlipayGatewayUrl().trim();
        // WHY: Alipay OpenAPI gateway defaults to GBK when decoding POST bodies containing Chinese characters
        // unless charset=utf-8 is explicitly carried on the URL query string and Content-Type header.
        String requestUrl = gatewayUrl.contains("charset=")
                ? gatewayUrl
                : gatewayUrl + (gatewayUrl.contains("?") ? "&charset=utf-8" : "?charset=utf-8");

        try {
            String responseBody = RestClient.builder()
                    .requestFactory(factory)
                    .build()
                    .post()
                    .uri(requestUrl)
                    .contentType(new MediaType("application", "x-www-form-urlencoded", StandardCharsets.UTF_8))
                    .body(formBody.toString())
                    .retrieve()
                    .body(String.class);
            if (responseBody == null || responseBody.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "支付宝网关返回空响应");
            }
            return objectMapper.readTree(responseBody);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用支付宝网关失败 [" + method + "]: " + ex.getMessage(), ex);
        }
    }

    static String signRsa2(String content, String rawPrivateKey) {
        try {
            byte[] keyBytes = Base64.getDecoder().decode(stripPemHeaders(rawPrivateKey));
            PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "支付宝 RSA2 签名失败，请核查 PKCS8 应用私钥格式: " + ex.getMessage(), ex);
        }
    }

    static boolean verifyRsa2Signature(String content, String signatureBase64, String rawPublicKey) {
        try {
            byte[] keyBytes = Base64.getDecoder().decode(stripPemHeaders(rawPublicKey));
            PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(keyBytes));
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update(content.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(signatureBase64));
        } catch (Exception ex) {
            return false;
        }
    }

    private static String buildCanonicalSignContent(TreeMap<String, String> sortedParams) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : sortedParams.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static String stripPemHeaders(String key) {
        return key.replaceAll("-----BEGIN [A-Z ]+-----", "")
                .replaceAll("-----END [A-Z ]+-----", "")
                .replaceAll("\\s+", "");
    }

    private static String formatYuanAmount(Long amountCents) {
        long safeCents = amountCents == null || amountCents <= 0L ? 1L : amountCents;
        return BigDecimal.valueOf(safeCents)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                .toPlainString();
    }

    private boolean hasRealAlipayPublicKey() {
        return properties.getAlipayPublicKey() != null && !properties.getAlipayPublicKey().isBlank();
    }

    private boolean hasRealAlipayCredentials() {
        return properties.getAlipayAppId() != null && !properties.getAlipayAppId().isBlank()
                && properties.getAlipayPrivateKey() != null && !properties.getAlipayPrivateKey().isBlank();
    }

    private String stripTrailingSlash(String url) {
        String value = (url == null || url.isBlank()) ? "https://pay.bootfather.com/checkout" : url.trim();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
