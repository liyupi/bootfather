package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraUserMessageEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 个人站内信收件箱数据访问 Mapper。
 */
@Mapper
public interface InfraUserMessageMapper extends BaseMapper<InfraUserMessageEntity> {
}
