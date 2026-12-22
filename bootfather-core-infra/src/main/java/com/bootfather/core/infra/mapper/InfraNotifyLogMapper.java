package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraNotifyLogEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 外发通知审计日志表（{@code bf_infra_notify_log}）持久化接口。
 */
@Mapper
public interface InfraNotifyLogMapper extends BaseMapper<InfraNotifyLogEntity> {
}
