package com.bootfather.module.pay.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/**
 * 支付渠道 Webhook 回调幂等事件账本实体（对应表 {@code bf_pay_webhook_event}，仅追加）。
 *
 * <p>通过唯一 {@code eventId} 配合分布式互斥锁，确保重复推送的第三方支付回调绝不触发二次入账。</p>
 */
@TableName("bf_pay_webhook_event")
public class PayWebhookEventEntity {

    /** 分布式雪花主键。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 关联订单所属租户 ID。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 第三方渠道回调全局唯一事件 ID（幂等键）。 */
    private String eventId;

    /** 支付渠道编码（WECHAT_PAY / ALIPAY / STRIPE）。 */
    private String channelCode;

    /** 关联平台支付单号。 */
    private String orderNo;

    /** HMAC 验签是否通过（1=通过，0=未通过）。 */
    private Integer signatureVerified;

    /** 原始回调 JSON 载荷留存（便于财务对账审计）。 */
    private String payloadJson;

    /** 回调处理完成时间。 */
    private LocalDateTime processedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getChannelCode() {
        return channelCode;
    }

    public void setChannelCode(String channelCode) {
        this.channelCode = channelCode;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public Integer getSignatureVerified() {
        return signatureVerified;
    }

    public void setSignatureVerified(Integer signatureVerified) {
        this.signatureVerified = signatureVerified;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public void setPayloadJson(String payloadJson) {
        this.payloadJson = payloadJson;
    }

    public LocalDateTime getProcessedAt() {
        return processedAt;
    }

    public void setProcessedAt(LocalDateTime processedAt) {
        this.processedAt = processedAt;
    }
}
