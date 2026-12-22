package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraStorageConfigEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 运行时动态对象存储配置 Mapper。
 */
@Mapper
public interface InfraStorageConfigMapper extends BaseMapper<InfraStorageConfigEntity> {
}
