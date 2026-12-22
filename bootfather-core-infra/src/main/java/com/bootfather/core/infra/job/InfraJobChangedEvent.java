package com.bootfather.core.infra.job;

import com.bootfather.core.infra.domain.InfraJobEntity;

/**
 * 定时任务定义变更事件（用于驱动 {@link InfraCronJobScheduler} 热更新调度计划，零循环依赖）。
 *
 * @param jobId   任务主键
 * @param deleted 是否已删除（为 {@code true} 时立即取消调度）
 * @param entity  最新任务快照（删除时可为空）
 */
public record InfraJobChangedEvent(
        Long jobId,
        boolean deleted,
        InfraJobEntity entity
) {
}
