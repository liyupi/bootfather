package com.bootfather.module.pay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.pay.domain.PayWebhookEventEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 支付回调幂等事件持久层 Mapper（{@code bf_pay_webhook_event}）。
 */
@Mapper
public interface PayWebhookEventMapper extends BaseMapper<PayWebhookEventEntity> {
}
