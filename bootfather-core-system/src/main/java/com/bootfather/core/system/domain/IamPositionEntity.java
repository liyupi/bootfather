package com.bootfather.core.system.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 企业组织岗位实体（{@code bf_iam_position}，与部门树配合完整表达组织职级结构）。
 */
@TableName("bf_iam_position")
public class IamPositionEntity extends AuditableEntity {

    /** 岗位唯一编码（同租户内唯一，如 {@code ARCH_LEAD} / {@code RD_ENG}）。 */
    private String positionCode;

    /** 岗位中文名称。 */
    private String positionName;

    /** 岗位职级序列（如 {@code P7} / {@code M2}）。 */
    private String gradeCode;

    /** 展示排序号。 */
    private Integer sortOrder;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

    /** 岗位职责说明。 */
    private String remark;

    public String getPositionCode() {
        return positionCode;
    }

    public void setPositionCode(String positionCode) {
        this.positionCode = positionCode;
    }

    public String getPositionName() {
        return positionName;
    }

    public void setPositionName(String positionName) {
        this.positionName = positionName;
    }

    public String getGradeCode() {
        return gradeCode;
    }

    public void setGradeCode(String gradeCode) {
        this.gradeCode = gradeCode;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
