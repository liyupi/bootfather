package com.bootfather.module.pay.seam;

/**
 * 支付渠道主动查单同步结果值对象。
 *
 * @param channelCode    规范化渠道编码
 * @param orderNo        平台支付单号
 * @param remoteStatus   渠道映射后的标准平台状态（PENDING / PAID / REFUNDED / CLOSED）
 * @param channelTradeNo 第三方交易流水号（未支付时为空串）
 * @param simulated      是否为无密钥离线仿真模式返回
 * @param message        同步说明
 */
public record OrderSyncResult(
        String channelCode,
        String orderNo,
        String remoteStatus,
        String channelTradeNo,
        boolean simulated,
        String message
) {
}
