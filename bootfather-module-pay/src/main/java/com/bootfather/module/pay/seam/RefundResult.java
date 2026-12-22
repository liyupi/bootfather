package com.bootfather.module.pay.seam;

/**
 * 支付渠道原路退款回执值对象。
 *
 * @param channelCode 渠道编码
 * @param orderNo     平台订单号
 * @param refundNo    渠道退款单号
 * @param success     是否退款受理成功
 * @param message     渠道返回说明
 */
public record RefundResult(
        String channelCode,
        String orderNo,
        String refundNo,
        boolean success,
        String message
) {
}
