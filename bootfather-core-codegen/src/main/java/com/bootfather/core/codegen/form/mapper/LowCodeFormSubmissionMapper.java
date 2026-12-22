package com.bootfather.core.codegen.form.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.codegen.form.domain.LowCodeFormSubmissionEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 动态表单提交记录持久层 Mapper。
 */
@Mapper
public interface LowCodeFormSubmissionMapper extends BaseMapper<LowCodeFormSubmissionEntity> {
}
