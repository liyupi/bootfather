package com.bootfather.module.pay.seam;

/**
 * 支付渠道下单会话与收银台凭证值对象。
 *
 * @param channelCode   渠道编码
 * @param orderNo       平台订单号
 * @param checkoutUrl   收银台跳转链接
 * @param qrCodeContent 二维码扫码内容（Native / 当面付）
 * @param prepayId      渠道预下单会话 ID
 * @param simulated     是否处于无商户密钥离线确定性仿真模式
 */
public record PaySessionResult(
        String channelCode,
        String orderNo,
        String checkoutUrl,
        String qrCodeContent,
        String prepayId,
        boolean simulated
) {
}
