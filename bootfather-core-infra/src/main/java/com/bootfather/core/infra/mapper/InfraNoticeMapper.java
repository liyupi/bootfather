package com.bootfather.core.infra.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.infra.domain.InfraNoticeEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 平台通知公告数据访问接口。
 */
@Mapper
public interface InfraNoticeMapper extends BaseMapper<InfraNoticeEntity> {
}
