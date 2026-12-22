package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraFileRecordEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 文件元数据记录数据访问接口。
 */
@Mapper
public interface InfraFileRecordMapper extends BaseMapper<InfraFileRecordEntity> {
}
