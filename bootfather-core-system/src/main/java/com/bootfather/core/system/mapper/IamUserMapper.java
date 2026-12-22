package com.bootfather.core.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.system.domain.IamUserEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IamUserMapper extends BaseMapper<IamUserEntity> {
}
