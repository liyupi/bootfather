package com.bootfather.module.pay.provider;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.module.pay.config.PayPluginProperties;
import com.bootfather.module.pay.domain.PayOrderEntity;
import com.bootfather.module.pay.seam.PaySessionResult;
import com.bootfather.module.pay.seam.PaymentChannelProvider;
import com.bootfather.module.pay.seam.RefundResult;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Stripe 全球支付与订阅渠道适配器（配置 {@code stripeApiKey} 后直连 Stripe REST Checkout Sessions API，未配置时走离线仿真）。
 */
@Component
@ConditionalOnProperty(
        prefix = "bootfather.plugins.pay",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class StripeChannelProvider implements PaymentChannelProvider {

    public static final String CHANNEL_CODE = "STRIPE";

    private final PayPluginProperties properties;
    private final ObjectMapper objectMapper;

    public StripeChannelProvider(PayPluginProperties properties) {
        this(properties, new ObjectMapper());
    }

    @Autowired
    public StripeChannelProvider(PayPluginProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String channelCode() {
        return CHANNEL_CODE;
    }

    @Override
    public PaySessionResult createPaySession(PayOrderEntity order) {
        if (!hasRealStripeKey()) {
            String token = HmacSignatureSupport.deterministicShortToken("STRIPE", order.getOrderNo());
            String base = stripTrailingSlash(properties.getCheckoutBaseUrl(), "https://pay.bootfather.com/checkout");
            String prepayId = "cs_test_" + token;
            String checkoutUrl = base + "/stripe/" + prepayId;
            return new PaySessionResult(CHANNEL_CODE, order.getOrderNo(), checkoutUrl, checkoutUrl, prepayId, true);
        }

        boolean subscription = "SUBSCRIPTION".equalsIgnoreCase(order.getOrderType());
        String currency = (order.getCurrency() == null || order.getCurrency().isBlank())
                ? "usd" : order.getCurrency().trim().toLowerCase(Locale.ROOT);
        long unitAmount = order.getAmountCents() == null || order.getAmountCents() <= 0L ? 100L : order.getAmountCents();
        String subject = (order.getProductTitle() == null || order.getProductTitle().isBlank())
                ? "BootFather Order " + order.getOrderNo() : order.getProductTitle().trim();

        Map<String, String> form = new LinkedHashMap<>();
        form.put("mode", subscription ? "subscription" : "payment");
        form.put("success_url", properties.getStripeSuccessUrl());
        form.put("cancel_url", properties.getStripeCancelUrl());
        form.put("client_reference_id", order.getOrderNo());
        form.put("line_items[0][price_data][currency]", currency);
        form.put("line_items[0][price_data][product_data][name]", subject);
        form.put("line_items[0][price_data][unit_amount]", String.valueOf(unitAmount));
        if (subscription) {
            form.put("line_items[0][price_data][recurring][interval]", "month");
        }
        form.put("line_items[0][quantity]", "1");

        JsonNode root = postStripeForm("/v1/checkout/sessions", form, "bf-checkout-" + order.getOrderNo());
        String sessionId = root.path("id").asString("");
        String checkoutUrl = root.path("url").asString("");
        if (sessionId.isBlank() || checkoutUrl.isBlank()) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "Stripe 创建 Checkout Session 返回缺少 id/url");
        }
        return new PaySessionResult(CHANNEL_CODE, order.getOrderNo(), checkoutUrl, checkoutUrl, sessionId, false);
    }

    @Override
    public boolean verifyWebhookSignature(String payload, String signature, String secret) {
        // 安全铁律：一旦配置真实 Stripe API Key，严禁接受内置默认开发密钥，并强制校验 t=/v1= 与 ±300s 防重放窗口。
        if (hasRealStripeKey()) {
            if (secret == null || secret.isBlank() || properties.isDefaultDevWebhookSecret(secret)) {
                return false;
            }
            return HmacSignatureSupport.verifyStripeSignatureStrict(payload, signature, secret);
        }
        if (!properties.isAllowDevWebhookHmac() || secret == null || secret.isBlank()) {
            return false;
        }
        return HmacSignatureSupport.verifyStripeOrStandardHmac(payload, signature, secret);
    }

    @Override
    public RefundResult refund(PayOrderEntity order, String reason) {
        String safeReason = (reason == null || reason.isBlank()) ? "requested_by_customer" : reason.trim();
        String extNo = order.getChannelTradeNo();
        if (!hasRealStripeKey()) {
            String token = HmacSignatureSupport.deterministicShortToken("STRIPE_REFUND", order.getOrderNo());
            String refundNo = "re_bf_" + token;
            return new RefundResult(CHANNEL_CODE, order.getOrderNo(), refundNo, true,
                    "Stripe refund accepted: " + safeReason);
        }
        // 生产真实密钥模式下绝不静默降级为模拟退款，缺少 pi_*/ch_* 时显式报错阻断假退款
        if (extNo == null || (!extNo.startsWith("pi_") && !extNo.startsWith("ch_"))) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "Stripe 真实模式退款缺少有效的 payment_intent (pi_*) 或 charge (ch_*) 流水号，请先同步账单或前往 Stripe 控制台处理");
        }

        Map<String, String> form = new LinkedHashMap<>();
        if (extNo.startsWith("pi_")) {
            form.put("payment_intent", extNo);
        } else {
            form.put("charge", extNo);
        }
        JsonNode root = postStripeForm("/v1/refunds", form, "bf-refund-" + order.getOrderNo());
        String refundId = root.path("id").asString("re_live_" + order.getOrderNo());
        return new RefundResult(CHANNEL_CODE, order.getOrderNo(), refundId, true,
                "Stripe refund succeeded: " + safeReason);
    }

    private JsonNode postStripeForm(String path, Map<String, String> formParams, String idempotencyKey) {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> entry : formParams.entrySet()) {
            if (!body.isEmpty()) {
                body.append('&');
            }
            body.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }

        int timeout = Math.min(60, Math.max(3, properties.getHttpTimeoutSeconds()));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(timeout));
        factory.setReadTimeout(Duration.ofSeconds(timeout));

        String baseUrl = stripTrailingSlash(properties.getStripeApiBaseUrl(), "https://api.stripe.com");
        String basicAuth = "Basic " + Base64.getEncoder()
                .encodeToString((properties.getStripeApiKey().trim() + ":").getBytes(StandardCharsets.UTF_8));

        try {
            RestClient.RequestBodySpec spec = RestClient.builder()
                    .requestFactory(factory)
                    .build()
                    .post()
                    .uri(baseUrl + path)
                    .header(HttpHeaders.AUTHORIZATION, basicAuth)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                spec.header("Idempotency-Key", idempotencyKey);
            }
            String raw = spec
                    .body(body.toString())
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "Stripe API 返回空响应");
            }
            return objectMapper.readTree(raw);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "调用 Stripe API 失败 [" + path + "]: " + ex.getMessage(), ex);
        }
    }

    private boolean hasRealStripeKey() {
        return properties.getStripeApiKey() != null && !properties.getStripeApiKey().isBlank();
    }

    private String stripTrailingSlash(String url, String fallbackUrl) {
        String value = (url == null || url.isBlank()) ? fallbackUrl : url.trim();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
