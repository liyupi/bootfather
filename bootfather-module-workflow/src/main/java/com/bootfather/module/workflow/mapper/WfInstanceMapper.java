package com.bootfather.module.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.workflow.domain.WfInstanceEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审批流程实例 Mapper。
 */
@Mapper
public interface WfInstanceMapper extends BaseMapper<WfInstanceEntity> {
}
