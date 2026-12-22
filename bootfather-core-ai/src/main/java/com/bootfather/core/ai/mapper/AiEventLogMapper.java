package com.bootfather.core.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.ai.domain.AiEventLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 不可篡改 AI 事件流审计日志 Mapper（{@code bf_ai_event_log}）。
 */
@Mapper
public interface AiEventLogMapper extends BaseMapper<AiEventLogEntity> {

    /**
     * 在数据库侧直接汇总当前租户 PII 脱敏拦截总次数，避免全表拉取事件日志引发内存压力。
     *
     * @return PII 累计脱敏字段数
     */
    @Select("SELECT COALESCE(SUM(pii_redacted_count), 0) FROM bf_ai_event_log WHERE pii_redacted_count > 0")
    long sumPiiRedactedCount();
}
