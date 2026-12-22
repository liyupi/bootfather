package com.bootfather.module.pay.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;
import java.time.LocalDateTime;

/**
 * 支付订单主实体（对应表 {@code bf_pay_order}）。
 *
 * <p>金额严格以最小货币单位分（{@code amountCents}）整数存储，避免浮点舍入误差。</p>
 */
@TableName("bf_pay_order")
public class PayOrderEntity extends AuditableEntity {

    /** 平台全局唯一支付单号（以 {@code BF} 前缀生成）。 */
    private String orderNo;

    /** 支付渠道编码（WECHAT_PAY / ALIPAY / STRIPE）。 */
    private String channelCode;

    /** 商品或订阅计划标题。 */
    private String productTitle;

    /** 订单金额（单位：分，正整数）。 */
    private Long amountCents;

    /** 币种代码（默认 CNY，跨境支持 USD 等 ISO-4217 码）。 */
    private String currency;

    /** 订单模式（ONE_TIME=一次性买断，SUBSCRIPTION=周期订阅）。 */
    private String orderType;

    /** 订单状态（PENDING / PAID / REFUNDED / CLOSED）。 */
    private String status;

    /** 第三方支付渠道返回的交易流水号。 */
    private String channelTradeNo;

    /** 支付成功入账时间。 */
    private LocalDateTime paidAt;

    /** 业务备注或退款原因记录。 */
    private String remark;

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public String getChannelCode() {
        return channelCode;
    }

    public void setChannelCode(String channelCode) {
        this.channelCode = channelCode;
    }

    public String getProductTitle() {
        return productTitle;
    }

    public void setProductTitle(String productTitle) {
        this.productTitle = productTitle;
    }

    public Long getAmountCents() {
        return amountCents;
    }

    public void setAmountCents(Long amountCents) {
        this.amountCents = amountCents;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getOrderType() {
        return orderType;
    }

    public void setOrderType(String orderType) {
        this.orderType = orderType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getChannelTradeNo() {
        return channelTradeNo;
    }

    public void setChannelTradeNo(String channelTradeNo) {
        this.channelTradeNo = channelTradeNo;
    }

    public LocalDateTime getPaidAt() {
        return paidAt;
    }

    public void setPaidAt(LocalDateTime paidAt) {
        this.paidAt = paidAt;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
