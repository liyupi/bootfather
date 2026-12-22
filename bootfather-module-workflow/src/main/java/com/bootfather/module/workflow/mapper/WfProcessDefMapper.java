package com.bootfather.module.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.workflow.domain.WfProcessDefEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审批流程定义 Mapper。
 */
@Mapper
public interface WfProcessDefMapper extends BaseMapper<WfProcessDefEntity> {
}
