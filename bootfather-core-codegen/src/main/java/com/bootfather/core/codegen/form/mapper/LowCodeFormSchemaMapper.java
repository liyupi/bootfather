package com.bootfather.core.codegen.form.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.bootfather.core.codegen.form.domain.LowCodeFormSchemaEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 动态表单 Schema 定义持久层 Mapper。
 */
@Mapper
public interface LowCodeFormSchemaMapper extends BaseMapper<LowCodeFormSchemaEntity> {

    /**
     * 原子递增指定动态表单的提交计数，避免高并发场景下读改写丢失更新。
     *
     * @param id 动态表单主键 ID
     * @return 受影响行数
     */
    @Update("UPDATE bf_lc_form_schema SET submission_count = COALESCE(submission_count, 0) + 1 "
            + "WHERE id = #{id} AND deleted = 0")
    int incrementSubmissionCount(@Param("id") Long id);

    /**
     * 原子递减指定动态表单的提交计数（保证不会减为负数）。
     *
     * @param id 动态表单主键 ID
     * @return 受影响行数
     */
    @Update("UPDATE bf_lc_form_schema SET submission_count = "
            + "CASE WHEN COALESCE(submission_count, 0) > 0 THEN submission_count - 1 ELSE 0 END "
            + "WHERE id = #{id} AND deleted = 0")
    int decrementSubmissionCount(@Param("id") Long id);
}
