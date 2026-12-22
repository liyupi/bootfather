package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraParamEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统参数数据访问接口。
 */
@Mapper
public interface InfraParamMapper extends BaseMapper<InfraParamEntity> {
}
