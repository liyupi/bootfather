package com.bootfather.module.chatbi.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.chatbi.domain.ChatBiPolicyEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * ChatBI 数据源白名单策略 Mapper。
 */
@Mapper
public interface ChatBiPolicyMapper extends BaseMapper<ChatBiPolicyEntity> {
}
