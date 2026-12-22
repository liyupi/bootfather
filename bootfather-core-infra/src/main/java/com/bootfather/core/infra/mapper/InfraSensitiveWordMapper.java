package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraSensitiveWordEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 敏感词词库数据访问 Mapper。
 */
@Mapper
public interface InfraSensitiveWordMapper extends BaseMapper<InfraSensitiveWordEntity> {
}
