package com.bootfather.core.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.system.domain.IamPositionEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 企业组织岗位数据访问接口。
 */
@Mapper
public interface IamPositionMapper extends BaseMapper<IamPositionEntity> {
}
