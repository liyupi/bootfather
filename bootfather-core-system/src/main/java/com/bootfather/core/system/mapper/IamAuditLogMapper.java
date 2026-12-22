package com.bootfather.core.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.system.domain.IamAuditLogEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IamAuditLogMapper extends BaseMapper<IamAuditLogEntity> {
}
