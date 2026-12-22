package com.bootfather.module.pay.seam;

import com.bootfather.module.pay.domain.PayOrderEntity;

/**
 * 多支付渠道统一能力缝隙（Capability Seam）。
 *
 * <p>解耦微信支付、支付宝与 Stripe 的下单会话、Webhook 验签与原路退款协议差异，
 * 业务层无需直接依赖任何第三方支付 SDK。</p>
 */
public interface PaymentChannelProvider {

    /**
     * 返回本实现负责的渠道编码（如 {@code WECHAT_PAY} / {@code ALIPAY} / {@code STRIPE}）。
     *
     * @return 规范化渠道编码
     */
    String channelCode();

    /**
     * 为待支付订单生成渠道收银台链接或扫码支付凭证。
     *
     * @param order 平台支付订单实体
     * @return 标准化支付会话结果
     */
    PaySessionResult createPaySession(PayOrderEntity order);

    /**
     * 校验第三方支付平台异步回调请求体的签名真伪（防伪造回调入账）。
     *
     * @param payload   原始 HTTP 请求体文本
     * @param signature 回调请求头中的签名串
     * @param secret    对应渠道配置的验签密钥
     * @return 验签通过返回 {@code true}
     */
    boolean verifyWebhookSignature(String payload, String signature, String secret);

    /**
     * 对已支付订单发起渠道原路退款。
     *
     * @param order  已支付订单实体
     * @param reason 退款说明
     * @return 标准化退款结果
     */
    RefundResult refund(PayOrderEntity order, String reason);

    /**
     * 向支付渠道发起未支付订单关单操作（防止过期后重复扣款）。
     *
     * @param order 待关闭订单实体
     * @return 若向真实远端渠道关单成功返回 {@code true}；离线仿真或不支持关单返回 {@code false}
     */
    default boolean closeOrder(PayOrderEntity order) {
        return false;
    }

    /**
     * 向支付渠道主动查询订单最新支付状态（用于 Webhook 丢失时的兜底主动对账同步）。
     *
     * @param order 平台支付订单实体
     * @return 渠道最新状态同步快照
     */
    default OrderSyncResult queryOrderStatus(PayOrderEntity order) {
        return new OrderSyncResult(
                channelCode(),
                order.getOrderNo(),
                order.getStatus(),
                order.getChannelTradeNo() == null ? "" : order.getChannelTradeNo(),
                true,
                "当前渠道处于离线仿真模式，保持平台本地订单状态"
        );
    }
}
