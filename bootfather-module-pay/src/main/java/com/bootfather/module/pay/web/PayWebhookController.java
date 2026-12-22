package com.bootfather.module.pay.web;

import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.module.pay.config.PayPluginProperties;
import com.bootfather.module.pay.provider.WeChatPayChannelProvider;
import com.bootfather.module.pay.service.PayCenterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 支付渠道公开 Webhook 异步回调接收端点（路径 {@code /api/v1/pay/webhooks/**} 已纳入白名单，
 * 由 HMAC-SHA256 / RSA2 验签与分布式锁事件幂等双重守护）。
 *
 * <p>同时兼容微信支付 APIv3 加密 JSON 回调（{@code Wechatpay-Timestamp/Nonce/Signature + AEAD_AES_256_GCM}）、
 * 支付宝官方表单异步通知（{@code application/x-www-form-urlencoded} 返回纯文本 {@code success}）、
 * Stripe Webhook 以及标准联调 JSON 回调。</p>
 */
@Tag(name = "Plugin - Payment Webhooks", description = "第三方支付异步通知回调接收器（HMAC/RSA2 验签 + 分布式锁幂等）")
@RestController
@RequestMapping("/api/v1/pay/webhooks")
@ConditionalOnProperty(
        prefix = "bootfather.plugins.pay",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class PayWebhookController {

    private final PayCenterService payCenterService;
    private final ObjectMapper objectMapper;
    private final PayPluginProperties properties;

    public PayWebhookController(PayCenterService payCenterService, ObjectMapper objectMapper) {
        this(payCenterService, objectMapper, new PayPluginProperties());
    }

    @Autowired
    public PayWebhookController(PayCenterService payCenterService,
                                ObjectMapper objectMapper,
                                PayPluginProperties properties) {
        this.payCenterService = payCenterService;
        this.objectMapper = objectMapper;
        this.properties = properties == null ? new PayPluginProperties() : properties;
    }

    /**
     * 接收支付宝官方 {@code application/x-www-form-urlencoded} 异步通知，验签入账后严格返回纯文本 {@code success}。
     *
     * @param formParams 支付宝表单回调键值对（含 {@code sign} / {@code sign_type} / {@code out_trade_no} 等）
     * @return 支付宝协议要求的纯文本 {@code success}
     */
    @Operation(summary = "接收支付宝官方 Form 表单异步通知（返回纯文本 success）")
    @PostMapping(
            value = "/alipay",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.TEXT_PLAIN_VALUE
    )
    public ResponseEntity<String> receiveAlipayFormWebhook(@RequestParam Map<String, String> formParams) {
        if (formParams == null || formParams.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "支付宝表单回调参数不能为空");
        }
        String signature = firstNonBlank(formParams.get("sign"));
        String canonicalSignContent = buildAlipayCanonicalContent(formParams);
        payCenterService.assertWebhookSignatureValid("ALIPAY", canonicalSignContent, signature);

        String eventId = firstNonBlank(
                formParams.get("notify_id"),
                formParams.get("trade_no"),
                formParams.get("out_trade_no"));
        String orderNo = firstNonBlank(formParams.get("out_trade_no"), formParams.get("orderNo"));
        String channelTradeNo = firstNonBlank(formParams.get("trade_no"), formParams.get("channelTradeNo"));
        String tradeStatus = firstNonBlank(formParams.get("trade_status"));

        // 安全红线：支付宝异步通知必须显式携带 trade_status，绝不允许空状态静默放行入账
        if (tradeStatus.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "支付宝回调缺少 trade_status 状态字段");
        }
        if (!"TRADE_SUCCESS".equalsIgnoreCase(tradeStatus) && !"TRADE_FINISHED".equalsIgnoreCase(tradeStatus)) {
            return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body("success");
        }
        verifyAlipayMerchantIdentity(formParams.get("app_id"), formParams.get("seller_id"));

        Long reportedAmountCents = parseYuanToCents(firstNonBlank(
                formParams.get("total_amount"), formParams.get("receipt_amount")));
        assertLiveAmountPresentIfRequired("ALIPAY", reportedAmountCents);
        payCenterService.handleWebhook(
                "ALIPAY", eventId, orderNo, channelTradeNo, canonicalSignContent, signature,
                reportedAmountCents, null);
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body("success");
    }

    /**
     * 向后兼容 9 参数调用重载（默认不传 {@code Wechatpay-Serial}，供单测与内部调用兼容）。
     */
    public ApiResponse<PayCenterService.WebhookProcessResult> receiveWebhook(
            String channel,
            String rawPayload,
            String paySignature,
            String stripeSignature,
            String wechatSignature,
            String alipaySignature,
            String wechatpayTimestamp,
            String wechatpayNonce,
            String wechatpaySignature) {
        return receiveWebhook(channel, rawPayload, paySignature, stripeSignature, wechatSignature,
                alipaySignature, wechatpayTimestamp, wechatpayNonce, wechatpaySignature, null);
    }

    @Operation(summary = "接收微信支付 APIv3 / 支付宝 / Stripe 异步支付成功 JSON 回调通知")
    @PostMapping("/{channel}")
    public ApiResponse<PayCenterService.WebhookProcessResult> receiveWebhook(
            @PathVariable String channel,
            @RequestBody String rawPayload,
            @RequestHeader(value = "X-Pay-Signature", required = false) String paySignature,
            @RequestHeader(value = "Stripe-Signature", required = false) String stripeSignature,
            @RequestHeader(value = "X-Wechat-Signature", required = false) String wechatSignature,
            @RequestHeader(value = "X-Alipay-Signature", required = false) String alipaySignature,
            @RequestHeader(value = "Wechatpay-Timestamp", required = false) String wechatpayTimestamp,
            @RequestHeader(value = "Wechatpay-Nonce", required = false) String wechatpayNonce,
            @RequestHeader(value = "Wechatpay-Signature", required = false) String wechatpaySignature,
            @RequestHeader(value = "Wechatpay-Serial", required = false) String wechatpaySerial) {
        if (rawPayload == null || rawPayload.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "Webhook 回调体不能为空");
        }
        String normalizedChannel = payCenterService.normalizeChannelCode(channel);
        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "Webhook JSON 解析失败: " + ex.getMessage());
        }

        String signature = resolveSignature(
                paySignature, stripeSignature, wechatSignature, alipaySignature,
                wechatpayTimestamp, wechatpayNonce, wechatpaySignature);

        String eventId = firstNonBlank(
                root.path("eventId").asString(""),
                root.path("event_id").asString(""),
                root.path("id").asString(""));
        String orderNo = firstNonBlank(
                root.path("orderNo").asString(""),
                root.path("order_no").asString(""),
                root.path("out_trade_no").asString(""),
                root.path("data").path("object").path("metadata").path("orderNo").asString(""),
                root.path("data").path("object").path("client_reference_id").asString(""));
        String channelTradeNo = firstNonBlank(
                root.path("channelTradeNo").asString(""),
                root.path("channel_trade_no").asString(""),
                root.path("transaction_id").asString(""),
                root.path("trade_no").asString(""),
                root.path("data").path("object").path("payment_intent").asString(""));

        // 微信支付 APIv3 加密回调：先验签并核验平台证书/公钥序列号，再解密 resource.ciphertext 提取真实单号与流水号
        JsonNode decryptedNode = null;
        JsonNode resourceNode = root.path("resource");
        String ciphertext = resourceNode.path("ciphertext").asString("");
        if (!ciphertext.isBlank()) {
            verifyWechatSerialIfConfigured(wechatpaySerial);
            payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
            String associatedData = resourceNode.path("associated_data").asString("");
            String nonce = resourceNode.path("nonce").asString("");
            String decryptedJson = WeChatPayChannelProvider.decryptWebhookResource(
                    associatedData, nonce, ciphertext, properties.getWechatApiV3Key());
            decryptedNode = parseJsonOrThrow(decryptedJson);
            verifyWechatMerchantIdentity(decryptedNode);
            // 优先采用 AEAD 解密后的可信单号与流水号，防止外层未加密 JSON 字段伪造覆盖
            orderNo = firstNonBlank(
                    decryptedNode.path("out_trade_no").asString(""),
                    decryptedNode.path("orderNo").asString(""),
                    orderNo);
            channelTradeNo = firstNonBlank(
                    decryptedNode.path("transaction_id").asString(""),
                    decryptedNode.path("channelTradeNo").asString(""),
                    channelTradeNo);
        } else {
            // 非密文路径也须在业务字段校验前先验签，避免泄露生产凭据配置预言机
            payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
        }

        // 语义状态强校验：仅真实支付成功事件才允许入账，其余合法签名通知安全忽略不推进 PAID
        PayCenterService.WebhookProcessResult ignored = checkSemanticSuccessOrIgnore(
                normalizedChannel, eventId, orderNo, rawPayload, signature, root, decryptedNode);
        if (ignored != null) {
            return ApiResponse.ok(ignored);
        }

        Long reportedAmountCents = extractReportedAmountCents(root, decryptedNode);
        String reportedCurrency = extractReportedCurrency(root, decryptedNode);
        assertLiveAmountPresentIfRequired(normalizedChannel, reportedAmountCents);

        PayCenterService.WebhookProcessResult result = payCenterService.handleWebhook(
                normalizedChannel, eventId, orderNo, channelTradeNo, rawPayload, signature,
                reportedAmountCents, reportedCurrency);
        return ApiResponse.ok(result);
    }

    private void verifyWechatSerialIfConfigured(String wechatpaySerial) {
        String expectedSerial = properties.getWechatPublicKeyId();
        if (expectedSerial != null && !expectedSerial.isBlank()
                && wechatpaySerial != null && !wechatpaySerial.isBlank()
                && !expectedSerial.trim().equalsIgnoreCase(wechatpaySerial.trim())) {
            throw new BootFatherException(StandardErrorCode.AUTH_UNAUTHORIZED,
                    "微信支付回调 Wechatpay-Serial 与已配置平台公钥/证书序列号不匹配");
        }
    }

    private void verifyWechatMerchantIdentity(JsonNode decryptedNode) {
        if (decryptedNode == null || decryptedNode.isMissingNode()) {
            return;
        }
        String expectedMchId = properties.getWechatMchId();
        String actualMchId = decryptedNode.path("mchid").asString("");
        if (expectedMchId != null && !expectedMchId.isBlank()
                && !expectedMchId.trim().equals(actualMchId.trim())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "微信支付回调商户号 mchid 与本系统配置不匹配");
        }
        String expectedAppId = properties.getWechatAppId();
        String actualAppId = decryptedNode.path("appid").asString("");
        if (expectedAppId != null && !expectedAppId.isBlank()
                && !expectedAppId.trim().equals(actualAppId.trim())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "微信支付回调应用号 appid 与本系统配置不匹配");
        }
    }

    private void assertLiveAmountPresentIfRequired(String normalizedChannel, Long reportedAmountCents) {
        if (reportedAmountCents != null) {
            return;
        }
        if ("WECHAT_PAY".equals(normalizedChannel)
                && properties.getWechatApiV3Key() != null && !properties.getWechatApiV3Key().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "微信支付生产回调缺少实付金额 amount.total");
        }
        if ("ALIPAY".equals(normalizedChannel)
                && properties.getAlipayAppId() != null && !properties.getAlipayAppId().isBlank()
                && properties.getAlipayPublicKey() != null && !properties.getAlipayPublicKey().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "支付宝生产回调缺少实付金额 total_amount");
        }
        if ("STRIPE".equals(normalizedChannel)
                && properties.getStripeApiKey() != null && !properties.getStripeApiKey().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "Stripe 生产回调缺少实付金额 amount_total");
        }
    }

    private PayCenterService.WebhookProcessResult checkSemanticSuccessOrIgnore(String normalizedChannel,
                                                                               String eventId,
                                                                               String orderNo,
                                                                               String rawPayload,
                                                                               String signature,
                                                                               JsonNode root,
                                                                               JsonNode decryptedNode) {
        if ("STRIPE".equals(normalizedChannel)) {
            boolean stripeLiveConfigured = properties.getStripeApiKey() != null && !properties.getStripeApiKey().isBlank();
            String eventType = root.path("type").asString("");
            String paymentStatus = root.path("data").path("object").path("payment_status").asString("");
            if (stripeLiveConfigured && eventType.isBlank()) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "Stripe 生产回调必须显式包含事件类型 type");
            }
            // 先忽略非 checkout.session.completed 事件（如 charge.refunded / invoice.paid），避免因缺少 payment_status 返 400 触发重试风暴
            if (!eventType.isBlank() && !"checkout.session.completed".equalsIgnoreCase(eventType)) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                return new PayCenterService.WebhookProcessResult(
                        eventId, normalizedChannel, orderNo, false, false, "IGNORED",
                        "Stripe 非已支付完成事件已忽略: type=" + eventType + ", payment_status=" + paymentStatus);
            }
            if (stripeLiveConfigured && paymentStatus.isBlank()) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "Stripe 生产回调必须显式包含 data.object.payment_status");
            }
            if (!paymentStatus.isBlank() && !"paid".equalsIgnoreCase(paymentStatus)) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                return new PayCenterService.WebhookProcessResult(
                        eventId, normalizedChannel, orderNo, false, false, "IGNORED",
                        "Stripe 非已支付完成事件已忽略: type=" + eventType + ", payment_status=" + paymentStatus);
            }
        } else if ("WECHAT_PAY".equals(normalizedChannel)) {
            boolean wechatLiveConfigured = properties.getWechatApiV3Key() != null && !properties.getWechatApiV3Key().isBlank();
            String eventType = root.path("event_type").asString("");
            String tradeState = firstNonBlank(
                    decryptedNode == null ? "" : decryptedNode.path("trade_state").asString(""),
                    root.path("trade_state").asString(""));
            if (wechatLiveConfigured && decryptedNode == null) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "微信支付 APIv3 生产回调必须包含合法加密 resource");
            }
            // 先忽略非交易成功通知（如 REFUND.SUCCESS / REFUND.CLOSED，其密文中仅含 refund_status 而无 trade_state）
            if (!eventType.isBlank() && !"TRANSACTION.SUCCESS".equalsIgnoreCase(eventType)) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                return new PayCenterService.WebhookProcessResult(
                        eventId, normalizedChannel, orderNo, false, false, "IGNORED",
                        "微信支付非交易成功通知已忽略: event_type=" + eventType + ", trade_state=" + tradeState);
            }
            if (wechatLiveConfigured && tradeState.isBlank()) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                        "微信支付 APIv3 生产回调必须包含合法 trade_state");
            }
            if (!tradeState.isBlank() && !"SUCCESS".equalsIgnoreCase(tradeState)) {
                payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
                return new PayCenterService.WebhookProcessResult(
                        eventId, normalizedChannel, orderNo, false, false, "IGNORED",
                        "微信支付非交易成功通知已忽略: event_type=" + eventType + ", trade_state=" + tradeState);
            }
        } else if ("ALIPAY".equals(normalizedChannel)) {
            payCenterService.assertWebhookSignatureValid(normalizedChannel, rawPayload, signature);
            String tradeStatus = firstNonBlank(
                    root.path("trade_status").asString(""),
                    root.path("tradeStatus").asString(""));
            if (tradeStatus.isBlank()) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "支付宝回调缺少 trade_status 状态字段");
            }
            if (!"TRADE_SUCCESS".equalsIgnoreCase(tradeStatus) && !"TRADE_FINISHED".equalsIgnoreCase(tradeStatus)) {
                return new PayCenterService.WebhookProcessResult(
                        eventId, normalizedChannel, orderNo, false, false, "IGNORED",
                        "支付宝非交易成功状态已忽略: " + tradeStatus);
            }
            verifyAlipayMerchantIdentity(root.path("app_id").asString(""), root.path("seller_id").asString(""));
        }
        return null;
    }

    private void verifyAlipayMerchantIdentity(String callbackAppId, String callbackSellerId) {
        String configuredAppId = properties.getAlipayAppId();
        if (configuredAppId != null && !configuredAppId.isBlank()) {
            if (callbackAppId == null || callbackAppId.isBlank()
                    || !configuredAppId.trim().equals(callbackAppId.trim())) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "支付宝回调缺少或 app_id 与当前商户配置不一致");
            }
        }
        String configuredSellerId = properties.getAlipaySellerId();
        if (configuredSellerId != null && !configuredSellerId.isBlank()) {
            if (callbackSellerId == null || callbackSellerId.isBlank()
                    || !configuredSellerId.trim().equals(callbackSellerId.trim())) {
                throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "支付宝回调缺少或 seller_id 与当前商户配置不一致");
            }
        }
    }

    private Long extractReportedAmountCents(JsonNode root, JsonNode decryptedNode) {
        if (decryptedNode != null) {
            JsonNode decryptedTotal = decryptedNode.path("amount").path("total");
            if (decryptedTotal.isIntegralNumber()) {
                return decryptedTotal.asLong();
            }
        }
        JsonNode wxTotal = root.path("amount").path("total");
        if (wxTotal.isIntegralNumber()) {
            return wxTotal.asLong();
        }
        JsonNode stripeAmount = root.path("data").path("object").path("amount_total");
        if (stripeAmount.isIntegralNumber()) {
            return stripeAmount.asLong();
        }
        JsonNode amountCents = root.path("amountCents");
        if (amountCents.isIntegralNumber()) {
            return amountCents.asLong();
        }
        JsonNode amountCentsSnake = root.path("amount_cents");
        if (amountCentsSnake.isIntegralNumber()) {
            return amountCentsSnake.asLong();
        }
        String totalAmountYuan = firstNonBlank(
                root.path("total_amount").asString(""),
                root.path("receipt_amount").asString(""));
        return parseYuanToCents(totalAmountYuan);
    }

    private String extractReportedCurrency(JsonNode root, JsonNode decryptedNode) {
        return firstNonBlank(
                decryptedNode == null ? "" : decryptedNode.path("amount").path("currency").asString(""),
                root.path("amount").path("currency").asString(""),
                root.path("data").path("object").path("currency").asString(""),
                root.path("currency").asString(""));
    }

    private Long parseYuanToCents(String yuanText) {
        if (yuanText == null || yuanText.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(yuanText.trim()).movePointRight(2).longValueExact();
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "支付回调金额格式非法: " + yuanText);
        }
    }

    private String resolveSignature(String paySignature,
                                    String stripeSignature,
                                    String wechatSignature,
                                    String alipaySignature,
                                    String wechatpayTimestamp,
                                    String wechatpayNonce,
                                    String wechatpaySignature) {
        String direct = firstNonBlank(paySignature, stripeSignature, wechatSignature, alipaySignature);
        if (!direct.isBlank()) {
            return direct;
        }
        if (wechatpaySignature != null && !wechatpaySignature.isBlank()) {
            if (wechatpayTimestamp != null && !wechatpayTimestamp.isBlank()
                    && wechatpayNonce != null && !wechatpayNonce.isBlank()) {
                return "timestamp=" + wechatpayTimestamp.trim()
                        + ",nonce=" + wechatpayNonce.trim()
                        + ",signature=" + wechatpaySignature.trim();
            }
            return wechatpaySignature.trim();
        }
        return "";
    }

    private String buildAlipayCanonicalContent(Map<String, String> params) {
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            String key = entry.getKey();
            String val = entry.getValue();
            if (key == null || "sign".equals(key) || "sign_type".equals(key) || val == null || val.isBlank()) {
                continue;
            }
            sorted.put(key, val);
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private JsonNode parseJsonOrThrow(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "解密后的回调 JSON 解析失败: " + ex.getMessage());
        }
    }

    private String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return "";
    }
}
