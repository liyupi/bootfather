package com.bootfather.module.pay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.pay.domain.PayOrderEntity;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 支付订单持久层 Mapper（{@code bf_pay_order}）。
 */
@Mapper
public interface PayOrderMapper extends BaseMapper<PayOrderEntity> {

    /**
     * 按支付渠道与订单状态在数据库层直接聚合单量与金额，避免全表 {@code selectList()} 加载引发 OOM。
     *
     * <p>MyBatis-Plus 多租户拦截器会自动注入当前租户条件。</p>
     *
     * @return 按渠道与状态分组的汇总结果列表
     */
    @Select("""
            SELECT channel_code AS channelCode,
                   status AS status,
                   COUNT(*) AS orderCount,
                   COALESCE(SUM(amount_cents), 0) AS totalAmountCents
            FROM bf_pay_order
            WHERE deleted = 0
            GROUP BY channel_code, status
            """)
    List<ChannelStatusAggregateRow> aggregateByChannelAndStatus();

    /**
     * 数据库聚合行投影（对应 {@link #aggregateByChannelAndStatus()}）。
     */
    class ChannelStatusAggregateRow {

        private String channelCode;
        private String status;
        private Long orderCount;
        private Long totalAmountCents;

        public String getChannelCode() {
            return channelCode;
        }

        public void setChannelCode(String channelCode) {
            this.channelCode = channelCode;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public Long getOrderCount() {
            return orderCount;
        }

        public void setOrderCount(Long orderCount) {
            this.orderCount = orderCount;
        }

        public Long getTotalAmountCents() {
            return totalAmountCents;
        }

        public void setTotalAmountCents(Long totalAmountCents) {
            this.totalAmountCents = totalAmountCents;
        }
    }
}
