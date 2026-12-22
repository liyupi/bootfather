package com.bootfather.module.chatbi.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.chatbi.domain.ChatBiQueryLogEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * ChatBI 查询安全审计日志 Mapper。
 */
@Mapper
public interface ChatBiQueryLogMapper extends BaseMapper<ChatBiQueryLogEntity> {
}
