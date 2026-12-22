package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraJobEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 定时任务定义数据访问接口。
 */
@Mapper
public interface InfraJobMapper extends BaseMapper<InfraJobEntity> {
}
