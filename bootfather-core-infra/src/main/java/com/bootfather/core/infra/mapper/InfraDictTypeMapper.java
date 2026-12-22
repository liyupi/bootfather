package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraDictTypeEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 数据字典类型数据访问接口。
 */
@Mapper
public interface InfraDictTypeMapper extends BaseMapper<InfraDictTypeEntity> {
}
