package com.bootfather.module.pay;

import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.lock.LocalFallbackLockService;
import com.bootfather.module.pay.config.PayPluginProperties;
import com.bootfather.module.pay.domain.PayOrderEntity;
import com.bootfather.module.pay.domain.PayWebhookEventEntity;
import com.bootfather.module.pay.event.PayOrderPaidEvent;
import com.bootfather.module.pay.mapper.PayOrderMapper;
import com.bootfather.module.pay.mapper.PayWebhookEventMapper;
import com.bootfather.module.pay.provider.AlipayChannelProvider;
import com.bootfather.module.pay.provider.HmacSignatureSupport;
import com.bootfather.module.pay.provider.StripeChannelProvider;
import com.bootfather.module.pay.provider.WeChatPayChannelProvider;
import com.bootfather.module.pay.seam.PaySessionResult;
import com.bootfather.module.pay.service.PayCenterService;
import com.bootfather.module.pay.web.PayWebhookController;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Stage 8 统一支付中心插件渠道会话、HMAC-SHA256 验签与 Webhook 幂等防重入单元测试。
 */
class PayChannelUnitTest {

    private PayPluginProperties properties;
    private WeChatPayChannelProvider weChatProvider;
    private AlipayChannelProvider alipayProvider;
    private StripeChannelProvider stripeProvider;

    @BeforeEach
    void setUp() {
        properties = new PayPluginProperties();
        // 默认 allowDevWebhookHmac=false 会拒绝开发密钥；单测显式开启演示 HMAC 并由独立用例断言默认关闭态
        properties.setAllowDevWebhookHmac(true);
        weChatProvider = new WeChatPayChannelProvider(properties);
        alipayProvider = new AlipayChannelProvider(properties);
        stripeProvider = new StripeChannelProvider(properties);
    }

    @Test
    @DisplayName("Default allowDevWebhookHmac=false rejects built-in dev HMAC signatures across all three channels")
    void defaultPropertiesRejectDevWebhookHmac() {
        PayPluginProperties strictProps = new PayPluginProperties();
        assertThat(strictProps.isAllowDevWebhookHmac()).isFalse();
        String payload = "{\"eventId\":\"evt_forged\",\"orderNo\":\"BF999\",\"amountCents\":100}";
        String wxSig = HmacSignatureSupport.computeHmacSha256Hex(payload, strictProps.getWechatWebhookSecret());
        String aliSig = "sha256=" + HmacSignatureSupport.computeHmacSha256Hex(payload, strictProps.getAlipayWebhookSecret());
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String stripeHeader = "t=" + ts + ",v1="
                + HmacSignatureSupport.computeHmacSha256Hex(ts + "." + payload, strictProps.getStripeWebhookSecret());

        assertThat(new WeChatPayChannelProvider(strictProps)
                .verifyWebhookSignature(payload, wxSig, strictProps.getWechatWebhookSecret())).isFalse();
        assertThat(new AlipayChannelProvider(strictProps)
                .verifyWebhookSignature(payload, aliSig, strictProps.getAlipayWebhookSecret())).isFalse();
        assertThat(new StripeChannelProvider(strictProps)
                .verifyWebhookSignature(payload, stripeHeader, strictProps.getStripeWebhookSecret())).isFalse();
    }

    @Test
    @DisplayName("WeChat, Alipay, and Stripe verify valid HMAC-SHA256 signatures and reject tampered payloads")
    void webhookSignaturesAcceptValidAndRejectTampered() {
        String payload = "{\"eventId\":\"evt_001\",\"orderNo\":\"BF202612030001\",\"amountCents\":9900}";

        String wxSig = HmacSignatureSupport.computeHmacSha256Hex(payload, properties.getWechatWebhookSecret());
        assertThat(weChatProvider.verifyWebhookSignature(payload, wxSig, properties.getWechatWebhookSecret())).isTrue();
        assertThat(weChatProvider.verifyWebhookSignature(payload + " ", wxSig, properties.getWechatWebhookSecret())).isFalse();
        assertThat(weChatProvider.verifyWebhookSignature(payload, "deadbeef", properties.getWechatWebhookSecret())).isFalse();

        String aliSig = "sha256=" + HmacSignatureSupport.computeHmacSha256Hex(payload, properties.getAlipayWebhookSecret());
        assertThat(alipayProvider.verifyWebhookSignature(payload, aliSig, properties.getAlipayWebhookSecret())).isTrue();
        assertThat(alipayProvider.verifyWebhookSignature(payload, "sha256=tampered", properties.getAlipayWebhookSecret())).isFalse();

        String ts = String.valueOf(Instant.now().getEpochSecond());
        String stripeV1 = HmacSignatureSupport.computeHmacSha256Hex(ts + "." + payload, properties.getStripeWebhookSecret());
        String stripeHeader = "t=" + ts + ",v1=" + stripeV1;
        assertThat(stripeProvider.verifyWebhookSignature(payload, stripeHeader, properties.getStripeWebhookSecret())).isTrue();
        assertThat(stripeProvider.verifyWebhookSignature(payload, "t=" + ts + ",v1=0000", properties.getStripeWebhookSecret()))
                .isFalse();

        // Expired Stripe timestamp (> 300s drift) MUST be rejected to prevent replay attacks
        String expiredTs = String.valueOf(Instant.now().minusSeconds(600).getEpochSecond());
        String expiredV1 = HmacSignatureSupport.computeHmacSha256Hex(
                expiredTs + "." + payload, properties.getStripeWebhookSecret());
        assertThat(stripeProvider.verifyWebhookSignature(
                payload, "t=" + expiredTs + ",v1=" + expiredV1, properties.getStripeWebhookSecret())).isFalse();
    }

    @Test
    @DisplayName("All three channels generate deterministic offline checkout URLs and QR codes")
    void checkoutCreationAcrossAllThreeChannels() {
        PayOrderEntity order = new PayOrderEntity();
        order.setOrderNo("BF20261203TEST01");
        order.setAmountCents(39900L);
        order.setCurrency("CNY");

        PaySessionResult wxSession = weChatProvider.createPaySession(order);
        assertThat(wxSession.channelCode()).isEqualTo("WECHAT_PAY");
        assertThat(wxSession.checkoutUrl()).contains("/wechat/BF20261203TEST01");
        assertThat(wxSession.qrCodeContent()).startsWith("weixin://wxpay/bizpayurl?pr=");
        assertThat(wxSession.prepayId()).startsWith("wx_prepay_");

        PaySessionResult aliSession = alipayProvider.createPaySession(order);
        assertThat(aliSession.channelCode()).isEqualTo("ALIPAY");
        assertThat(aliSession.checkoutUrl()).contains("/alipay/BF20261203TEST01");
        assertThat(aliSession.qrCodeContent()).startsWith("https://qr.alipay.com/bf_");
        assertThat(aliSession.prepayId()).startsWith("ali_trade_");

        PaySessionResult stripeSession = stripeProvider.createPaySession(order);
        assertThat(stripeSession.channelCode()).isEqualTo("STRIPE");
        assertThat(stripeSession.checkoutUrl()).contains("/stripe/cs_test_");
        assertThat(stripeSession.prepayId()).startsWith("cs_test_");
    }

    @Test
    @DisplayName("PayCenterService rejects forged webhook with HTTP 400 B0100 and enforces eventId idempotency")
    void webhookRejectsInvalidSignatureAndPreventsDoubleCredit() {
        PayOrderMapper orderMapper = mock(PayOrderMapper.class);
        PayWebhookEventMapper eventMapper = mock(PayWebhookEventMapper.class);

        PayOrderEntity order = new PayOrderEntity();
        order.setId(501L);
        order.setTenantId(0L);
        order.setOrderNo("BF20261203IDEM01");
        order.setChannelCode("WECHAT_PAY");
        order.setProductTitle("BootFather 企业商用模板");
        order.setAmountCents(79900L);
        order.setStatus("PENDING");

        AtomicReference<PayWebhookEventEntity> storedEvent = new AtomicReference<>();
        when(orderMapper.selectOne(any())).thenReturn(order);
        when(orderMapper.updateById(any(PayOrderEntity.class))).thenReturn(1);
        when(eventMapper.selectOne(any())).thenAnswer(inv -> storedEvent.get());
        when(eventMapper.insert(any(PayWebhookEventEntity.class))).thenAnswer(inv -> {
            storedEvent.set(inv.getArgument(0));
            return 1;
        });

        PayCenterService service = new PayCenterService(
                orderMapper,
                eventMapper,
                List.of(weChatProvider, alipayProvider, stripeProvider),
                new LocalFallbackLockService(),
                properties
        );

        String payload = "{\"eventId\":\"evt_idem_01\",\"orderNo\":\"BF20261203IDEM01\",\"channelTradeNo\":\"wx_tx_888\"}";

        assertThatThrownBy(() -> service.handleWebhook(
                "wechat", "evt_idem_01", "BF20261203IDEM01", "wx_tx_888", payload, "forged-sig"))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> {
                    BootFatherException bfe = (BootFatherException) ex;
                    assertThat(bfe.getErrorCode()).isEqualTo(StandardErrorCode.BAD_REQUEST);
                    assertThat(bfe.getErrorCode().code()).isEqualTo("B0100");
                    assertThat(bfe.getErrorCode().httpStatus()).isEqualTo(400);
                });

        String validSig = HmacSignatureSupport.computeHmacSha256Hex(payload, properties.getWechatWebhookSecret());
        PayCenterService.WebhookProcessResult first = service.handleWebhook(
                "WECHAT_PAY", "evt_idem_01", "BF20261203IDEM01", "wx_tx_888", payload, validSig);
        assertThat(first.processed()).isTrue();
        assertThat(first.idempotentDuplicate()).isFalse();
        assertThat(first.orderStatus()).isEqualTo("PAID");
        assertThat(order.getStatus()).isEqualTo("PAID");

        PayCenterService.WebhookProcessResult duplicate = service.handleWebhook(
                "WECHAT_PAY", "evt_idem_01", "BF20261203IDEM01", "wx_tx_888", payload, validSig);
        assertThat(duplicate.processed()).isFalse();
        assertThat(duplicate.idempotentDuplicate()).isTrue();
        assertThat(duplicate.orderStatus()).isEqualTo("PAID");

        verify(orderMapper, times(1)).updateById(any(PayOrderEntity.class));
        verify(eventMapper, times(1)).insert(any(PayWebhookEventEntity.class));
    }

    @Test
    @DisplayName("AlipayChannelProvider verifies real RSA2 SHA256withRSA webhook signatures when alipayPublicKey is set")
    void alipayVerifiesRsa2WebhookSignature() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        KeyPair pair = keyGen.generateKeyPair();
        String privBase64 = Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        String pubBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        PayPluginProperties rsaProps = new PayPluginProperties();
        rsaProps.setAlipayAppId("2026000000000001");
        rsaProps.setAlipayPrivateKey(privBase64);
        rsaProps.setAlipayPublicKey(pubBase64);
        AlipayChannelProvider rsaAlipay = new AlipayChannelProvider(rsaProps);

        String payload = "out_trade_no=BF20261204RSA2&trade_status=TRADE_SUCCESS";
        java.security.Signature signer = java.security.Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String rsaSig = Base64.getEncoder().encodeToString(signer.sign());

        assertThat(rsaAlipay.verifyWebhookSignature(payload, rsaSig, rsaProps.getAlipayWebhookSecret())).isTrue();
        assertThat(rsaAlipay.verifyWebhookSignature(payload + "x", rsaSig, rsaProps.getAlipayWebhookSecret())).isFalse();
    }

    @Test
    @DisplayName("WeChatPayChannelProvider builds valid WECHATPAY2-SHA256-RSA2048 header and decrypts AEAD_AES_256_GCM")
    void wechatV3RsaAuthorizationAndAesGcmWebhookDecryption() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        KeyPair pair = keyGen.generateKeyPair();
        String privBase64 = Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        String pubBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        String body = "{\"out_trade_no\":\"BF20261204WX01\",\"amount\":{\"total\":1}}";
        String authHeader = WeChatPayChannelProvider.buildAuthorizationHeader(
                "POST", "/v3/pay/transactions/native", body,
                "1900000001", "SERIAL123456", privBase64, 1796376000L, "nonce1234567890");
        assertThat(authHeader)
                .startsWith("WECHATPAY2-SHA256-RSA2048 ")
                .contains("mchid=\"1900000001\"")
                .contains("serial_no=\"SERIAL123456\"")
                .contains("signature=\"");

        String sigB64 = authHeader.substring(authHeader.indexOf("signature=\"") + 11, authHeader.length() - 1);
        String expectedMessage = "POST\n/v3/pay/transactions/native\n1796376000\nnonce1234567890\n" + body + "\n";
        java.security.Signature verifier = java.security.Signature.getInstance("SHA256withRSA");
        verifier.initVerify(pair.getPublic());
        verifier.update(expectedMessage.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(verifier.verify(Base64.getDecoder().decode(sigB64))).isTrue();

        // AEAD_AES_256_GCM encrypt + decrypt round-trip (official WeChat Pay APIv3 webhook cipher)
        String apiV3Key = "0123456789ABCDEF0123456789ABCDEF";
        String nonce = "123456789012";
        String aad = "transaction";
        String plainJson = "{\"out_trade_no\":\"BF20261204WX01\",\"trade_state\":\"SUCCESS\"}";
        javax.crypto.Cipher enc = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        enc.init(javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec(apiV3Key.getBytes(java.nio.charset.StandardCharsets.UTF_8), "AES"),
                new javax.crypto.spec.GCMParameterSpec(128, nonce.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        enc.updateAAD(aad.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String ciphertextB64 = Base64.getEncoder().encodeToString(
                enc.doFinal(plainJson.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        String decrypted = WeChatPayChannelProvider.decryptWebhookResource(aad, nonce, ciphertextB64, apiV3Key);
        assertThat(decrypted).isEqualTo(plainJson);

        // WeChat Pay APIv3 RSA2 webhook verification via WeChat public key
        PayPluginProperties wxRsaProps = new PayPluginProperties();
        wxRsaProps.setWechatPublicKey(pubBase64);
        WeChatPayChannelProvider wxRsaProvider = new WeChatPayChannelProvider(wxRsaProps);
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String wxNonce = "wxnonce001";
        String webhookMsg = ts + "\n" + wxNonce + "\n" + plainJson + "\n";
        java.security.Signature signer = java.security.Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(webhookMsg.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String compositeSig = "timestamp=" + ts + ",nonce=" + wxNonce + ",signature="
                + Base64.getEncoder().encodeToString(signer.sign());
        assertThat(wxRsaProvider.verifyWebhookSignature(plainJson, compositeSig, wxRsaProps.getWechatWebhookSecret()))
                .isTrue();
        assertThat(wxRsaProvider.verifyWebhookSignature(plainJson + "!", compositeSig,
                wxRsaProps.getWechatWebhookSecret())).isFalse();

        // Expired WeChat V3 timestamp (> 300s drift) MUST be rejected
        String oldTs = String.valueOf(Instant.now().minusSeconds(600).getEpochSecond());
        java.security.Signature oldSigner = java.security.Signature.getInstance("SHA256withRSA");
        oldSigner.initSign(pair.getPrivate());
        oldSigner.update((oldTs + "\n" + wxNonce + "\n" + plainJson + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String expiredComposite = "timestamp=" + oldTs + ",nonce=" + wxNonce + ",signature="
                + Base64.getEncoder().encodeToString(oldSigner.sign());
        assertThat(wxRsaProvider.verifyWebhookSignature(plainJson, expiredComposite, wxRsaProps.getWechatWebhookSecret()))
                .isFalse();
    }

    @Test
    @DisplayName("PayCenterService emits PayOrderPaidEvent, closes/syncs orders, and aggregates via SQL without selectList")
    void payCenterEmitsEventClosesSyncsAndAggregatesViaSql() {
        PayOrderMapper orderMapper = mock(PayOrderMapper.class);
        PayWebhookEventMapper eventMapper = mock(PayWebhookEventMapper.class);
        List<Object> publishedEvents = new ArrayList<>();
        ApplicationEventPublisher publisher = publishedEvents::add;

        PayOrderEntity order = new PayOrderEntity();
        order.setId(8801L);
        order.setTenantId(1001L);
        order.setOrderNo("BF20261205EVT01");
        order.setChannelCode("WECHAT_PAY");
        order.setProductTitle("BootFather Enterprise");
        order.setAmountCents(299900L);
        order.setCurrency("CNY");
        order.setOrderType("ONE_TIME");
        order.setStatus("PENDING");

        when(orderMapper.selectById(8801L)).thenReturn(order);
        when(orderMapper.selectOne(any())).thenReturn(order);
        when(orderMapper.updateById(any(PayOrderEntity.class))).thenReturn(1);
        when(eventMapper.selectOne(any())).thenReturn(null);

        PayCenterService service = new PayCenterService(
                orderMapper, eventMapper, List.of(weChatProvider, alipayProvider, stripeProvider),
                new LocalFallbackLockService(), properties, publisher);

        // 1. Webhook transitions PENDING -> PAID and emits PayOrderPaidEvent
        String payload = "{\"eventId\":\"evt_paid_evt\",\"orderNo\":\"BF20261205EVT01\",\"channelTradeNo\":\"wx_1001\"}";
        String sig = HmacSignatureSupport.computeHmacSha256Hex(payload, properties.getWechatWebhookSecret());
        service.handleWebhook("wechat", "evt_paid_evt", "BF20261205EVT01", "wx_1001", payload, sig);
        assertThat(publishedEvents).hasSize(1);
        assertThat(publishedEvents.get(0)).isInstanceOf(PayOrderPaidEvent.class);
        PayOrderPaidEvent paidEvent = (PayOrderPaidEvent) publishedEvents.get(0);
        assertThat(paidEvent.getOrderNo()).isEqualTo("BF20261205EVT01");
        assertThat(paidEvent.getTenantId()).isEqualTo(1001L);
        assertThat(paidEvent.getAmountCents()).isEqualTo(299900L);

        // 2. Close a PENDING order and sync it
        PayOrderEntity pendingOrder = new PayOrderEntity();
        pendingOrder.setId(8802L);
        pendingOrder.setOrderNo("BF20261205CLS01");
        pendingOrder.setChannelCode("WECHAT_PAY");
        pendingOrder.setStatus("PENDING");
        when(orderMapper.selectById(8802L)).thenReturn(pendingOrder);
        PayCenterService.OrderSyncView synced = service.syncOrder("8802");
        assertThat(synced.order().status()).isEqualTo("PENDING");
        assertThat(synced.simulated()).isTrue();
        PayCenterService.PayOrderView closed = service.closeOrder("8802", "超时关闭");
        assertThat(closed.status()).isEqualTo("CLOSED");

        // 3. Reconcile summary uses SQL GROUP BY aggregation and NEVER calls selectList()
        PayOrderMapper.ChannelStatusAggregateRow paidRow = new PayOrderMapper.ChannelStatusAggregateRow();
        paidRow.setChannelCode("WECHAT_PAY");
        paidRow.setStatus("PAID");
        paidRow.setOrderCount(3L);
        paidRow.setTotalAmountCents(90000L);
        PayOrderMapper.ChannelStatusAggregateRow refundRow = new PayOrderMapper.ChannelStatusAggregateRow();
        refundRow.setChannelCode("ALIPAY");
        refundRow.setStatus("REFUNDED");
        refundRow.setOrderCount(1L);
        refundRow.setTotalAmountCents(20000L);
        when(orderMapper.aggregateByChannelAndStatus()).thenReturn(List.of(paidRow, refundRow));
        when(eventMapper.selectCount(any())).thenReturn(4L);

        PayCenterService.PayReconcileSummaryView summary = service.reconcileSummary();
        assertThat(summary.totalOrders()).isEqualTo(4L);
        assertThat(summary.paidOrders()).isEqualTo(3L);
        assertThat(summary.refundedOrders()).isEqualTo(1L);
        assertThat(summary.paidAmountCents()).isEqualTo(90000L);
        assertThat(summary.refundedAmountCents()).isEqualTo(20000L);
        assertThat(summary.verifiedWebhookEvents()).isEqualTo(4L);
        verify(orderMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("PayWebhookController supports Alipay form-urlencoded returning 'success' and WeChat V3 encrypted payload")
    void webhookControllerSupportsAlipayFormAndWeChatV3EncryptedResource() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        KeyPair pair = keyGen.generateKeyPair();
        String pubBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String apiV3Key = "0123456789ABCDEF0123456789ABCDEF";

        PayPluginProperties liveProps = new PayPluginProperties();
        liveProps.setWechatPublicKey(pubBase64);
        liveProps.setWechatApiV3Key(apiV3Key);
        liveProps.setAlipayPublicKey(pubBase64);
        assertThat(liveProps.getWechatNotifyUrl()).isEqualTo("https://bootfather.com/api/v1/pay/webhooks/wechat");

        PayOrderMapper orderMapper = mock(PayOrderMapper.class);
        PayWebhookEventMapper eventMapper = mock(PayWebhookEventMapper.class);
        PayOrderEntity wxOrder = new PayOrderEntity();
        wxOrder.setId(9101L);
        wxOrder.setTenantId(0L);
        wxOrder.setOrderNo("BF20261205WXV3");
        wxOrder.setChannelCode("WECHAT_PAY");
        wxOrder.setAmountCents(9900L);
        wxOrder.setCurrency("CNY");
        wxOrder.setStatus("PENDING");
        PayOrderEntity aliOrder = new PayOrderEntity();
        aliOrder.setId(9102L);
        aliOrder.setTenantId(0L);
        aliOrder.setOrderNo("BF20261205ALIFORM");
        aliOrder.setChannelCode("ALIPAY");
        aliOrder.setStatus("PENDING");

        when(orderMapper.selectOne(any())).thenReturn(wxOrder, aliOrder);
        when(orderMapper.updateById(any(PayOrderEntity.class))).thenReturn(1);
        when(eventMapper.selectOne(any())).thenReturn(null);

        PayCenterService service = new PayCenterService(
                orderMapper, eventMapper,
                List.of(new WeChatPayChannelProvider(liveProps), new AlipayChannelProvider(liveProps),
                        new StripeChannelProvider(liveProps)),
                new LocalFallbackLockService(), liveProps, null);
        PayWebhookController controller = new PayWebhookController(service, new ObjectMapper(), liveProps);

        // WeChat V3 encrypted notification (with real official trade_state + amount.total fields)
        String nonce = "123456789012";
        String aad = "transaction";
        String plainResource = "{\"out_trade_no\":\"BF20261205WXV3\",\"transaction_id\":\"4200001999\","
                + "\"trade_state\":\"SUCCESS\",\"amount\":{\"total\":9900,\"currency\":\"CNY\"}}";
        javax.crypto.Cipher enc = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        enc.init(javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec(apiV3Key.getBytes(java.nio.charset.StandardCharsets.UTF_8), "AES"),
                new javax.crypto.spec.GCMParameterSpec(128, nonce.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        enc.updateAAD(aad.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String cipherB64 = Base64.getEncoder().encodeToString(
                enc.doFinal(plainResource.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String wxBody = "{\"id\":\"EV-WX-V3-001\",\"resource\":{\"associated_data\":\"transaction\","
                + "\"nonce\":\"123456789012\",\"ciphertext\":\"" + cipherB64 + "\"}}";
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String hdrNonce = "hdrnonce001";
        java.security.Signature wxSigner = java.security.Signature.getInstance("SHA256withRSA");
        wxSigner.initSign(pair.getPrivate());
        wxSigner.update((ts + "\n" + hdrNonce + "\n" + wxBody + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String wxSigB64 = Base64.getEncoder().encodeToString(wxSigner.sign());

        var wxResp = controller.receiveWebhook("wechat", wxBody, null, null, null, null, ts, hdrNonce, wxSigB64);
        assertThat(wxResp.data().processed()).isTrue();
        assertThat(wxResp.data().orderNo()).isEqualTo("BF20261205WXV3");
        assertThat(wxOrder.getStatus()).isEqualTo("PAID");

        // Alipay form-urlencoded notification returning plain text "success"
        Map<String, String> aliForm = new LinkedHashMap<>();
        aliForm.put("notify_id", "ali_notify_999");
        aliForm.put("out_trade_no", "BF20261205ALIFORM");
        aliForm.put("trade_no", "20261205220014999");
        aliForm.put("trade_status", "TRADE_SUCCESS");
        String canonical = "notify_id=ali_notify_999&out_trade_no=BF20261205ALIFORM"
                + "&trade_no=20261205220014999&trade_status=TRADE_SUCCESS";
        java.security.Signature aliSigner = java.security.Signature.getInstance("SHA256withRSA");
        aliSigner.initSign(pair.getPrivate());
        aliSigner.update(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        aliForm.put("sign", Base64.getEncoder().encodeToString(aliSigner.sign()));
        aliForm.put("sign_type", "RSA2");

        ResponseEntity<String> aliResp = controller.receiveAlipayFormWebhook(aliForm);
        assertThat(aliResp.getBody()).isEqualTo("success");
        assertThat(aliOrder.getStatus()).isEqualTo("PAID");
    }

    @Test
    @DisplayName("P0-3: Real RSA2/Stripe keys unconditionally reject forged dev HMAC; semantic, channel, amount & currency checks hold")
    void p0HardeningRejectsForgedDevHmacCrossChannelAmountAndSemanticMismatch() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        KeyPair pair = keyGen.generateKeyPair();
        String pubBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        // 1. Forged dev HMAC MUST fail when WeChat/Alipay RSA2 public key or live Stripe key is configured
        PayPluginProperties prodProps = new PayPluginProperties();
        prodProps.setWechatPublicKey(pubBase64);
        prodProps.setAlipayPublicKey(pubBase64);
        prodProps.setAlipayAppId("2026000000000099");
        prodProps.setStripeApiKey("sk_live_test_key_001");

        WeChatPayChannelProvider prodWx = new WeChatPayChannelProvider(prodProps);
        AlipayChannelProvider prodAli = new AlipayChannelProvider(prodProps);
        StripeChannelProvider prodStripe = new StripeChannelProvider(prodProps);

        String payload = "{\"eventId\":\"evt_forge\",\"orderNo\":\"BF_FORGE\"}";
        String forgedWxHmac = HmacSignatureSupport.computeHmacSha256Hex(payload, prodProps.getWechatWebhookSecret());
        String forgedAliHmac = HmacSignatureSupport.computeHmacSha256Hex(payload, prodProps.getAlipayWebhookSecret());
        String nowTs = String.valueOf(Instant.now().getEpochSecond());
        String forgedStripeDevHmac = "t=" + nowTs + ",v1=" + HmacSignatureSupport.computeHmacSha256Hex(
                nowTs + "." + payload, prodProps.getStripeWebhookSecret());

        assertThat(prodWx.verifyWebhookSignature(payload, forgedWxHmac, prodProps.getWechatWebhookSecret())).isFalse();
        assertThat(prodAli.verifyWebhookSignature(payload, forgedAliHmac, prodProps.getAlipayWebhookSecret())).isFalse();
        assertThat(prodStripe.verifyWebhookSignature(payload, forgedStripeDevHmac, prodProps.getStripeWebhookSecret()))
                .isFalse();

        // 2. Cross-channel spoofing, amount mismatch, currency mismatch, and unpaid semantic events
        PayOrderMapper orderMapper = mock(PayOrderMapper.class);
        PayWebhookEventMapper eventMapper = mock(PayWebhookEventMapper.class);
        PayOrderEntity alipayOrder = new PayOrderEntity();
        alipayOrder.setId(9901L);
        alipayOrder.setTenantId(0L);
        alipayOrder.setOrderNo("BF_ALI_001");
        alipayOrder.setChannelCode("ALIPAY");
        alipayOrder.setAmountCents(39900L);
        alipayOrder.setCurrency("CNY");
        alipayOrder.setStatus("PENDING");

        when(orderMapper.selectOne(any())).thenReturn(alipayOrder);
        when(eventMapper.selectOne(any())).thenReturn(null);

        PayCenterService service = new PayCenterService(
                orderMapper, eventMapper, List.of(weChatProvider, alipayProvider, stripeProvider),
                new LocalFallbackLockService(), properties);
        PayWebhookController controller = new PayWebhookController(service, new ObjectMapper(), properties);

        // 2a. Stripe webhook trying to settle an ALIPAY order -> BAD_REQUEST
        String crossChannelPayload = "{\"id\":\"evt_cross_1\",\"type\":\"checkout.session.completed\","
                + "\"data\":{\"object\":{\"client_reference_id\":\"BF_ALI_001\",\"payment_status\":\"paid\","
                + "\"amount_total\":39900,\"currency\":\"cny\"}}}";
        String crossSig = "t=" + nowTs + ",v1=" + HmacSignatureSupport.computeHmacSha256Hex(
                nowTs + "." + crossChannelPayload, properties.getStripeWebhookSecret());
        assertThatThrownBy(() -> controller.receiveWebhook(
                "stripe", crossChannelPayload, null, crossSig, null, null, null, null, null))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("渠道");
        assertThat(alipayOrder.getStatus()).isEqualTo("PENDING");

        // 2b. Stripe unpaid session -> safely ignored, order stays PENDING
        alipayOrder.setChannelCode("STRIPE");
        String unpaidStripePayload = "{\"id\":\"evt_unpaid_1\",\"type\":\"checkout.session.completed\","
                + "\"data\":{\"object\":{\"client_reference_id\":\"BF_ALI_001\",\"payment_status\":\"unpaid\","
                + "\"amount_total\":39900,\"currency\":\"cny\"}}}";
        String unpaidSig = "t=" + nowTs + ",v1=" + HmacSignatureSupport.computeHmacSha256Hex(
                nowTs + "." + unpaidStripePayload, properties.getStripeWebhookSecret());
        var unpaidResp = controller.receiveWebhook(
                "stripe", unpaidStripePayload, null, unpaidSig, null, null, null, null, null);
        assertThat(unpaidResp.data().processed()).isFalse();
        assertThat(alipayOrder.getStatus()).isEqualTo("PENDING");

        // 2c. Tampered paid amount (1 cent vs 39900 cents) -> BAD_REQUEST
        String wrongAmountPayload = "{\"id\":\"evt_amt_1\",\"type\":\"checkout.session.completed\","
                + "\"data\":{\"object\":{\"client_reference_id\":\"BF_ALI_001\",\"payment_status\":\"paid\","
                + "\"amount_total\":1,\"currency\":\"cny\"}}}";
        String wrongAmtSig = "t=" + nowTs + ",v1=" + HmacSignatureSupport.computeHmacSha256Hex(
                nowTs + "." + wrongAmountPayload, properties.getStripeWebhookSecret());
        assertThatThrownBy(() -> controller.receiveWebhook(
                "stripe", wrongAmountPayload, null, wrongAmtSig, null, null, null, null, null))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("金额");
        assertThat(alipayOrder.getStatus()).isEqualTo("PENDING");

        // 2d. Currency mismatch (USD vs CNY) -> BAD_REQUEST
        String wrongCurrencyPayload = "{\"id\":\"evt_cur_1\",\"type\":\"checkout.session.completed\","
                + "\"data\":{\"object\":{\"client_reference_id\":\"BF_ALI_001\",\"payment_status\":\"paid\","
                + "\"amount_total\":39900,\"currency\":\"usd\"}}}";
        String wrongCurSig = "t=" + nowTs + ",v1=" + HmacSignatureSupport.computeHmacSha256Hex(
                nowTs + "." + wrongCurrencyPayload, properties.getStripeWebhookSecret());
        assertThatThrownBy(() -> controller.receiveWebhook(
                "stripe", wrongCurrencyPayload, null, wrongCurSig, null, null, null, null, null))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("币种");

        // 2e. Alipay form webhook with blank trade_status MUST be rejected (no empty fallback!)
        Map<String, String> missingStatusForm = new LinkedHashMap<>();
        missingStatusForm.put("notify_id", "ali_no_status");
        missingStatusForm.put("out_trade_no", "BF_ALI_001");
        String canonicalMissing = "notify_id=ali_no_status&out_trade_no=BF_ALI_001";
        missingStatusForm.put("sign", HmacSignatureSupport.computeHmacSha256Hex(
                canonicalMissing, properties.getAlipayWebhookSecret()));
        assertThatThrownBy(() -> controller.receiveAlipayFormWebhook(missingStatusForm))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("trade_status");

        verify(eventMapper, never()).insert(any(PayWebhookEventEntity.class));
    }

    @Test
    @DisplayName("v1.2.4 hardening: live Stripe & WeChat modes never silently fake simulated refunds")
    void livePayModesRejectFakeSimulatedRefundFallback() {
        PayPluginProperties liveStripeProps = new PayPluginProperties();
        liveStripeProps.setStripeApiKey("sk_live_mock_key_for_unit_test");
        StripeChannelProvider liveStripe = new StripeChannelProvider(liveStripeProps);

        PayOrderEntity subOrder = new PayOrderEntity();
        subOrder.setOrderNo("BF_SUB_001");
        subOrder.setChannelCode("STRIPE");
        subOrder.setChannelTradeNo("TX-evt_sub_1");
        subOrder.setAmountCents(9900L);
        assertThatThrownBy(() -> liveStripe.refund(subOrder, "客户申请退款"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.BAD_REQUEST);

        PayPluginProperties liveWxProps = new PayPluginProperties();
        liveWxProps.setWechatAppId("wx1234567890");
        liveWxProps.setWechatMchId("1900000001");
        liveWxProps.setWechatCertSerialNo("SERIAL001");
        liveWxProps.setWechatPrivateKey("FAKE_PEM_FOR_CREDENTIAL_FLAG_ONLY");
        WeChatPayChannelProvider liveWx = new WeChatPayChannelProvider(liveWxProps);

        PayOrderEntity simWxOrder = new PayOrderEntity();
        simWxOrder.setOrderNo("BF_WX_SIM_001");
        simWxOrder.setChannelCode("WECHAT_PAY");
        simWxOrder.setChannelTradeNo("wx_prepay_demo_123");
        simWxOrder.setAmountCents(100L);
        assertThatThrownBy(() -> liveWx.refund(simWxOrder, "模拟单拒绝真渠道假退款"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.BAD_REQUEST);

        PayPluginProperties liveAliProps = new PayPluginProperties();
        liveAliProps.setAlipayAppId("2021000000000001");
        liveAliProps.setAlipayPrivateKey("FAKE_RSA_PRIVATE_KEY_FOR_FLAG_ONLY");
        AlipayChannelProvider liveAli = new AlipayChannelProvider(liveAliProps);

        PayOrderEntity simAliOrder = new PayOrderEntity();
        simAliOrder.setOrderNo("BF_ALI_SIM_001");
        simAliOrder.setChannelCode("ALIPAY");
        simAliOrder.setChannelTradeNo("ali_trade_demo_123");
        simAliOrder.setAmountCents(100L);
        assertThatThrownBy(() -> liveAli.refund(simAliOrder, "支付宝模拟单拒绝假退款"))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.BAD_REQUEST);
    }

    @Test
    @DisplayName("v1.2.7 hardening: live Stripe & WeChat non-payment webhooks return 200 IGNORED while incomplete payment events still fail 400")
    void liveNonPaymentWebhooksIgnoredWhileMissingPaymentStatusStillRejected() throws Exception {
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        KeyPair pair = keyGen.generateKeyPair();
        String pubBase64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String apiV3Key = "0123456789ABCDEF0123456789ABCDEF";

        PayPluginProperties liveProps = new PayPluginProperties();
        liveProps.setStripeApiKey("sk_live_key_999");
        liveProps.setStripeWebhookSecret("whsec_live_secret_999");
        liveProps.setWechatPublicKey(pubBase64);
        liveProps.setWechatApiV3Key(apiV3Key);

        PayOrderMapper orderMapper = mock(PayOrderMapper.class);
        PayWebhookEventMapper eventMapper = mock(PayWebhookEventMapper.class);
        PayCenterService service = new PayCenterService(
                orderMapper, eventMapper,
                List.of(new WeChatPayChannelProvider(liveProps), new AlipayChannelProvider(liveProps),
                        new StripeChannelProvider(liveProps)),
                new LocalFallbackLockService(), liveProps, null);
        PayWebhookController controller = new PayWebhookController(service, new ObjectMapper(), liveProps);

        String nowTs = String.valueOf(Instant.now().getEpochSecond());

        // 1. Live Stripe charge.refunded (no payment_status) -> 200 IGNORED (not 400!)
        String stripeRefundPayload = "{\"id\":\"evt_ref_1\",\"type\":\"charge.refunded\","
                + "\"data\":{\"object\":{\"id\":\"ch_1\",\"refunded\":true}}}";
        String stripeRefundSig = "t=" + nowTs + ",v1=" + HmacSignatureSupport.computeHmacSha256Hex(
                nowTs + "." + stripeRefundPayload, liveProps.getStripeWebhookSecret());
        var stripeRefundResp = controller.receiveWebhook(
                "stripe", stripeRefundPayload, null, stripeRefundSig, null, null, null, null, null);
        assertThat(stripeRefundResp.data().processed()).isFalse();
        assertThat(stripeRefundResp.data().orderStatus()).isEqualTo("IGNORED");

        // 2. Live Stripe checkout.session.completed missing payment_status -> still 400 BAD_REQUEST
        String stripeIncompletePayload = "{\"id\":\"evt_bad_1\",\"type\":\"checkout.session.completed\","
                + "\"data\":{\"object\":{\"client_reference_id\":\"BF_1\"}}}";
        String stripeIncompleteSig = "t=" + nowTs + ",v1=" + HmacSignatureSupport.computeHmacSha256Hex(
                nowTs + "." + stripeIncompletePayload, liveProps.getStripeWebhookSecret());
        assertThatThrownBy(() -> controller.receiveWebhook(
                "stripe", stripeIncompletePayload, null, stripeIncompleteSig, null, null, null, null, null))
                .isInstanceOf(BootFatherException.class)
                .extracting(e -> ((BootFatherException) e).getErrorCode())
                .isEqualTo(StandardErrorCode.BAD_REQUEST);

        // 3. Live WeChat REFUND.SUCCESS (decrypted JSON has refund_status, no trade_state) -> 200 IGNORED
        String nonce = "123456789012";
        String aad = "refund";
        String plainRefund = "{\"out_trade_no\":\"BF_WX_REF_1\",\"refund_status\":\"SUCCESS\"}";
        javax.crypto.Cipher enc = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        enc.init(javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec(apiV3Key.getBytes(java.nio.charset.StandardCharsets.UTF_8), "AES"),
                new javax.crypto.spec.GCMParameterSpec(128, nonce.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        enc.updateAAD(aad.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String cipherB64 = Base64.getEncoder().encodeToString(
                enc.doFinal(plainRefund.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String wxRefundBody = "{\"id\":\"EV-WX-REF-001\",\"event_type\":\"REFUND.SUCCESS\","
                + "\"resource\":{\"associated_data\":\"refund\",\"nonce\":\"" + nonce
                + "\",\"ciphertext\":\"" + cipherB64 + "\"}}";
        String hdrNonce = "hdrref001";
        java.security.Signature wxSigner = java.security.Signature.getInstance("SHA256withRSA");
        wxSigner.initSign(pair.getPrivate());
        wxSigner.update((nowTs + "\n" + hdrNonce + "\n" + wxRefundBody + "\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String wxRefundSig = Base64.getEncoder().encodeToString(wxSigner.sign());

        var wxRefundResp = controller.receiveWebhook(
                "wechat", wxRefundBody, null, null, null, null, nowTs, hdrNonce, wxRefundSig);
        assertThat(wxRefundResp.data().processed()).isFalse();
        assertThat(wxRefundResp.data().orderStatus()).isEqualTo("IGNORED");
    }
}
