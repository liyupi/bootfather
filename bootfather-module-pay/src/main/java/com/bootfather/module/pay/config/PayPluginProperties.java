package com.bootfather.module.pay.config;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 统一支付中心插件配置属性（{@code bootfather.plugins.pay.*}）。
 *
 * <p>默认内置开发态确定性 Webhook 验签密钥与离线仿真收银台以支持无商户号零成本联调；
 * 当填入真实支付宝（{@code alipayAppId + alipayPrivateKey}）或 Stripe（{@code stripeApiKey}）凭证后，
 * 对应渠道自动切换为真实公网 API 下单与签名校验，生产环境务必通过环境变量注入密钥。</p>
 */
@ConfigurationProperties(prefix = "bootfather.plugins.pay")
public class PayPluginProperties {

    /** 内置开发态微信回调默认密钥（仅离线仿真模式生效，生产配置真实证书/公钥后自动禁用）。 */
    public static final String DEFAULT_WECHAT_WEBHOOK_SECRET = "bf-wechat-dev-webhook-secret";

    /** 内置开发态支付宝回调默认密钥（仅离线仿真模式生效，生产配置真实公钥/私钥后自动禁用）。 */
    public static final String DEFAULT_ALIPAY_WEBHOOK_SECRET = "bf-alipay-dev-webhook-secret";

    /** 内置开发态 Stripe 回调默认密钥（仅离线仿真模式生效，生产配置真实 API Key 后自动禁用）。 */
    public static final String DEFAULT_STRIPE_WEBHOOK_SECRET = "bf-stripe-dev-webhook-secret";

    /** 是否启用支付中心插件（默认开启，关闭后全量路由与定时/回调处理零残留卸载）。 */
    private boolean enabled = true;

    /**
     * 是否允许开发态 HMAC 回调验签（默认 false；真实 RSA2/Stripe 凭证生效时无条件禁用 HMAC 降级）。
     */
    private boolean allowDevWebhookHmac = false;

    /** 微信支付回调 HMAC-SHA256 验签密钥（开发态仿真与自定义网关转发）。 */
    private String wechatWebhookSecret = DEFAULT_WECHAT_WEBHOOK_SECRET;

    /** 微信支付绑定公众号 / 小程序 / 开放平台 AppId（留空走离线仿真）。 */
    private String wechatAppId = "";

    /** 微信支付直连商户号 mchid（留空走离线仿真）。 */
    private String wechatMchId = "";

    /** 商户 API 证书序列号（用于构造 WECHATPAY2-SHA256-RSA2048 鉴权头）。 */
    private String wechatCertSerialNo = "";

    /** 商户 API 私钥（PKCS8 PEM / Base64 内容，或以 {@code file:} 开头的本地 PEM 文件路径）。 */
    private String wechatPrivateKey = "";

    /** 微信支付 APIv3 32 字节密钥（用于回调密文 AEAD_AES_256_GCM 解密）。 */
    private String wechatApiV3Key = "";

    /** 微信支付公钥 ID（如 {@code PUB_KEY_ID_...}，用于微信支付公钥模式请求头与回调验签匹配）。 */
    private String wechatPublicKeyId = "";

    /** 微信支付公钥内容（X.509 PEM / Base64，或以 {@code file:} 开头的本地路径，可选）。 */
    private String wechatPublicKey = "";

    /** 微信支付异步回调通知地址（Native 预下单必填 HTTPS URL）。 */
    private String wechatNotifyUrl = "https://bootfather.com/api/v1/pay/webhooks/wechat";

    /** 微信支付 APIv3 根地址。 */
    private String wechatApiBaseUrl = "https://api.mch.weixin.qq.com";

    /** 微信支付 Native 预下单默认过期分钟数（RFC3339 {@code time_expire}，<= 0 表示不传）。 */
    private int wechatOrderExpireMinutes = 15;

    /** 支付宝回调 HMAC-SHA256 验签密钥（开发态仿真与自定义转发验签）。 */
    private String alipayWebhookSecret = DEFAULT_ALIPAY_WEBHOOK_SECRET;

    /** Stripe Webhook 验签密钥（{@code whsec_...}）。 */
    private String stripeWebhookSecret = DEFAULT_STRIPE_WEBHOOK_SECRET;

    /** 离线仿真收银台根地址。 */
    private String checkoutBaseUrl = "https://pay.bootfather.com/checkout";

    /** 支付宝开放平台应用 APPID（留空时走离线仿真）。 */
    private String alipayAppId = "";

    /** 支付宝应用私钥（PKCS8 Base64，支持含或不含 PEM 头尾）。 */
    private String alipayPrivateKey = "";

    /** 支付宝公钥（X.509 Base64，用于真实 RSA2 异步回调与同步回执验签）。 */
    private String alipayPublicKey = "";

    /** 支付宝开放平台网关（沙箱默认 https://openapi-sandbox.dl.alipaydev.com/gateway.do，生产 https://openapi.alipay.com/gateway.do）。 */
    private String alipayGatewayUrl = "https://openapi.alipay.com/gateway.do";

    /** 支付宝异步通知公网回调地址（可选）。 */
    private String alipayNotifyUrl = "";

    /** 支付宝商户收款账号 PID（可选，配置后回调携带 {@code seller_id} 时强制校验一致）。 */
    private String alipaySellerId = "";

    /** Stripe API Secret Key（测试模式 {@code sk_test_...} 或生产模式 {@code sk_live_...}，留空走离线仿真）。 */
    private String stripeApiKey = "";

    /** Stripe REST API 根地址。 */
    private String stripeApiBaseUrl = "https://api.stripe.com";

    /** Stripe Checkout 支付成功回跳地址。 */
    private String stripeSuccessUrl = "https://bootfather.com/pay/success?session_id={CHECKOUT_SESSION_ID}";

    /** Stripe Checkout 取消支付回跳地址。 */
    private String stripeCancelUrl = "https://bootfather.com/pay/cancel";

    /** 真实支付上游 HTTP 超时秒数。 */
    private int httpTimeoutSeconds = 15;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isAllowDevWebhookHmac() {
        return allowDevWebhookHmac;
    }

    public void setAllowDevWebhookHmac(boolean allowDevWebhookHmac) {
        this.allowDevWebhookHmac = allowDevWebhookHmac;
    }

    public String getWechatWebhookSecret() {
        return wechatWebhookSecret;
    }

    public void setWechatWebhookSecret(String wechatWebhookSecret) {
        this.wechatWebhookSecret = wechatWebhookSecret;
    }

    public String getWechatAppId() {
        return wechatAppId;
    }

    public void setWechatAppId(String wechatAppId) {
        this.wechatAppId = wechatAppId;
    }

    public String getWechatMchId() {
        return wechatMchId;
    }

    public void setWechatMchId(String wechatMchId) {
        this.wechatMchId = wechatMchId;
    }

    public String getWechatCertSerialNo() {
        return wechatCertSerialNo;
    }

    public void setWechatCertSerialNo(String wechatCertSerialNo) {
        this.wechatCertSerialNo = wechatCertSerialNo;
    }

    public String getWechatPrivateKey() {
        return wechatPrivateKey;
    }

    public void setWechatPrivateKey(String wechatPrivateKey) {
        this.wechatPrivateKey = wechatPrivateKey;
    }

    public String getWechatApiV3Key() {
        return wechatApiV3Key;
    }

    public void setWechatApiV3Key(String wechatApiV3Key) {
        this.wechatApiV3Key = wechatApiV3Key;
    }

    public String getWechatPublicKeyId() {
        return wechatPublicKeyId;
    }

    public void setWechatPublicKeyId(String wechatPublicKeyId) {
        this.wechatPublicKeyId = wechatPublicKeyId;
    }

    public String getWechatPublicKey() {
        return wechatPublicKey;
    }

    public void setWechatPublicKey(String wechatPublicKey) {
        this.wechatPublicKey = wechatPublicKey;
    }

    public String getWechatNotifyUrl() {
        return wechatNotifyUrl;
    }

    public void setWechatNotifyUrl(String wechatNotifyUrl) {
        this.wechatNotifyUrl = wechatNotifyUrl;
    }

    public String getWechatApiBaseUrl() {
        return wechatApiBaseUrl;
    }

    public void setWechatApiBaseUrl(String wechatApiBaseUrl) {
        this.wechatApiBaseUrl = wechatApiBaseUrl;
    }

    public int getWechatOrderExpireMinutes() {
        return wechatOrderExpireMinutes;
    }

    public void setWechatOrderExpireMinutes(int wechatOrderExpireMinutes) {
        this.wechatOrderExpireMinutes = wechatOrderExpireMinutes;
    }

    public String getAlipayWebhookSecret() {
        return alipayWebhookSecret;
    }

    public void setAlipayWebhookSecret(String alipayWebhookSecret) {
        this.alipayWebhookSecret = alipayWebhookSecret;
    }

    public String getStripeWebhookSecret() {
        return stripeWebhookSecret;
    }

    public void setStripeWebhookSecret(String stripeWebhookSecret) {
        this.stripeWebhookSecret = stripeWebhookSecret;
    }

    public String getCheckoutBaseUrl() {
        return checkoutBaseUrl;
    }

    public void setCheckoutBaseUrl(String checkoutBaseUrl) {
        this.checkoutBaseUrl = checkoutBaseUrl;
    }

    public String getAlipayAppId() {
        return alipayAppId;
    }

    public void setAlipayAppId(String alipayAppId) {
        this.alipayAppId = alipayAppId;
    }

    public String getAlipayPrivateKey() {
        return alipayPrivateKey;
    }

    public void setAlipayPrivateKey(String alipayPrivateKey) {
        this.alipayPrivateKey = alipayPrivateKey;
    }

    public String getAlipayPublicKey() {
        return alipayPublicKey;
    }

    public void setAlipayPublicKey(String alipayPublicKey) {
        this.alipayPublicKey = alipayPublicKey;
    }

    public String getAlipayGatewayUrl() {
        return alipayGatewayUrl;
    }

    public void setAlipayGatewayUrl(String alipayGatewayUrl) {
        this.alipayGatewayUrl = alipayGatewayUrl;
    }

    public String getAlipayNotifyUrl() {
        return alipayNotifyUrl;
    }

    public void setAlipayNotifyUrl(String alipayNotifyUrl) {
        this.alipayNotifyUrl = alipayNotifyUrl;
    }

    public String getAlipaySellerId() {
        return alipaySellerId;
    }

    public void setAlipaySellerId(String alipaySellerId) {
        this.alipaySellerId = alipaySellerId;
    }

    public String getStripeApiKey() {
        return stripeApiKey;
    }

    public void setStripeApiKey(String stripeApiKey) {
        this.stripeApiKey = stripeApiKey;
    }

    public String getStripeApiBaseUrl() {
        return stripeApiBaseUrl;
    }

    public void setStripeApiBaseUrl(String stripeApiBaseUrl) {
        this.stripeApiBaseUrl = stripeApiBaseUrl;
    }

    public String getStripeSuccessUrl() {
        return stripeSuccessUrl;
    }

    public void setStripeSuccessUrl(String stripeSuccessUrl) {
        this.stripeSuccessUrl = stripeSuccessUrl;
    }

    public String getStripeCancelUrl() {
        return stripeCancelUrl;
    }

    public void setStripeCancelUrl(String stripeCancelUrl) {
        this.stripeCancelUrl = stripeCancelUrl;
    }

    public int getHttpTimeoutSeconds() {
        return httpTimeoutSeconds;
    }

    public void setHttpTimeoutSeconds(int httpTimeoutSeconds) {
        this.httpTimeoutSeconds = httpTimeoutSeconds;
    }

    /**
     * 判断给定密钥是否仍为内置开发态默认占位密钥（生产真实渠道下严禁使用默认开发密钥）。
     *
     * @param secret 待检查的密钥
     * @return 若匹配任一内置默认密钥则返回 {@code true}
     */
    public boolean isDefaultDevWebhookSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            return false;
        }
        String trimmed = secret.trim();
        return DEFAULT_WECHAT_WEBHOOK_SECRET.equals(trimmed)
                || DEFAULT_ALIPAY_WEBHOOK_SECRET.equals(trimmed)
                || DEFAULT_STRIPE_WEBHOOK_SECRET.equals(trimmed);
    }

    /**
     * 按规范化渠道编码解析对应的 Webhook 验签密钥。
     *
     * @param channelCode 渠道编码（WECHAT_PAY / ALIPAY / STRIPE）
     * @return 对应渠道验签密钥
     */
    public String resolveWebhookSecret(String channelCode) {
        if (channelCode == null) {
            return "";
        }
        return switch (channelCode.trim().toUpperCase(Locale.ROOT)) {
            case "WECHAT_PAY" -> wechatWebhookSecret;
            case "ALIPAY" -> alipayWebhookSecret;
            case "STRIPE" -> stripeWebhookSecret;
            default -> "";
        };
    }
}
