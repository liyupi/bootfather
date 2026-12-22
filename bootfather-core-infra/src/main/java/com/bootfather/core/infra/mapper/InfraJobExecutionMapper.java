package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraJobExecutionEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 定时任务执行历史数据访问接口。
 */
@Mapper
public interface InfraJobExecutionMapper extends BaseMapper<InfraJobExecutionEntity> {
}
