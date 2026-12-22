package com.bootfather.core.tenant.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.tenant.domain.TenantPackageEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * SaaS 多租户功能菜单套餐 Mapper。
 */
@Mapper
public interface TenantPackageMapper extends BaseMapper<TenantPackageEntity> {
}
