package com.bootfather.module.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.module.workflow.domain.WfTaskEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 审批任务明细 Mapper。
 */
@Mapper
public interface WfTaskMapper extends BaseMapper<WfTaskEntity> {
}
