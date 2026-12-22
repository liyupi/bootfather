package com.bootfather.module.aibridge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.aibridge.domain.BridgeConnectorEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 外部 AI 平台连接器持久层 Mapper（{@code bf_bridge_connector}）。
 */
@Mapper
public interface BridgeConnectorMapper extends BaseMapper<BridgeConnectorEntity> {
}
