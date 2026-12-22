package com.bootfather.module.social.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.social.domain.SocialBindingEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 第三方社交账号绑定持久层 Mapper（{@code bf_social_binding}）。
 */
@Mapper
public interface SocialBindingMapper extends BaseMapper<SocialBindingEntity> {
}
