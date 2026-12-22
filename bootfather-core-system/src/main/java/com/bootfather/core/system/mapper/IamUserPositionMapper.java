package com.bootfather.core.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.system.domain.IamUserPositionEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户与岗位多对多关联 Mapper。
 */
@Mapper
public interface IamUserPositionMapper extends BaseMapper<IamUserPositionEntity> {
}
