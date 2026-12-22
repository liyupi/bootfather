package com.bootfather.module.pay.event;

import java.time.LocalDateTime;
import org.springframework.context.ApplicationEvent;

/**
 * 支付订单成功入账领域事件（Spring {@link ApplicationEvent}）。
 *
 * <p>当任意支付渠道（微信 / 支付宝 / Stripe）通过 Webhook 回调验签或主动对账同步将订单推进至
 * {@code PAID} 状态时发布，供上层商业模板（如会员开通、授权签发、课程解锁、发票触发）零耦合监听响应。</p>
 */
public class PayOrderPaidEvent extends ApplicationEvent {

    private final Long orderId;
    private final Long tenantId;
    private final String orderNo;
    private final String channelCode;
    private final String channelTradeNo;
    private final Long amountCents;
    private final String currency;
    private final String orderType;
    private final String productTitle;
    private final LocalDateTime paidAt;

    public PayOrderPaidEvent(Object source,
                             Long orderId,
                             Long tenantId,
                             String orderNo,
                             String channelCode,
                             String channelTradeNo,
                             Long amountCents,
                             String currency,
                             String orderType,
                             String productTitle,
                             LocalDateTime paidAt) {
        super(source);
        this.orderId = orderId;
        this.tenantId = tenantId;
        this.orderNo = orderNo;
        this.channelCode = channelCode;
        this.channelTradeNo = channelTradeNo;
        this.amountCents = amountCents;
        this.currency = currency;
        this.orderType = orderType;
        this.productTitle = productTitle;
        this.paidAt = paidAt;
    }

    public Long getOrderId() {
        return orderId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public String getChannelCode() {
        return channelCode;
    }

    public String getChannelTradeNo() {
        return channelTradeNo;
    }

    public Long getAmountCents() {
        return amountCents;
    }

    public String getCurrency() {
        return currency;
    }

    public String getOrderType() {
        return orderType;
    }

    public String getProductTitle() {
        return productTitle;
    }

    public LocalDateTime getPaidAt() {
        return paidAt;
    }
}
