package com.bootfather.core.tenant.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.tenant.domain.TenantAccountEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 租户主档数据访问接口。
 */
@Mapper
public interface TenantAccountMapper extends BaseMapper<TenantAccountEntity> {
}
