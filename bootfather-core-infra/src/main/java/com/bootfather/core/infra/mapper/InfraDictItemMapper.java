package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraDictItemEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 数据字典明细项数据访问接口。
 */
@Mapper
public interface InfraDictItemMapper extends BaseMapper<InfraDictItemEntity> {
}
