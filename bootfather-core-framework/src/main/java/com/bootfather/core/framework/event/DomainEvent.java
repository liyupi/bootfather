package com.bootfather.core.framework.event;

import java.time.Instant;
import java.util.UUID;

/**
 * 领域事件标记契约（供模块间松耦合异步/同步协作，例如登录审计、配额变更、审批回调）。
 */
public interface DomainEvent {

    /**
     * 事件全局唯一标识。
     *
     * @return 事件 ID
     */
    default String eventId() {
        return UUID.randomUUID().toString();
    }

    /**
     * 事件产生时间（UTC）。
     *
     * @return 产生时间戳
     */
    Instant occurredAt();

    /**
     * 事件所属租户标识。
     *
     * @return 租户 ID
     */
    default Long tenantId() {
        return 0L;
    }
}
