package com.bootfather.core.system.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 组织部门树实体（{@code bf_iam_department}，采用物化祖先路径 {@code ancestors} 高效支持子部门数据权限展开）。
 */
@TableName("bf_iam_department")
public class IamDepartmentEntity extends AuditableEntity {

    /** 上级部门 ID（根节点为 0）。 */
    private Long parentId;

    /** 物化祖先路径（例如 {@code 0,100}），用于 O(1) 前缀匹配子部门树。 */
    private String ancestors;

    /** 部门编码。 */
    private String deptCode;

    /** 部门名称。 */
    private String deptName;

    /** 部门负责人姓名。 */
    private String leaderName;

    /** 排序号。 */
    private Integer sortOrder;

    /** 状态（ACTIVE / DISABLED）。 */
    private String status;

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }

    public String getAncestors() {
        return ancestors;
    }

    public void setAncestors(String ancestors) {
        this.ancestors = ancestors;
    }

    public String getDeptCode() {
        return deptCode;
    }

    public void setDeptCode(String deptCode) {
        this.deptCode = deptCode;
    }

    public String getDeptName() {
        return deptName;
    }

    public void setDeptName(String deptName) {
        this.deptName = deptName;
    }

    public String getLeaderName() {
        return leaderName;
    }

    public void setLeaderName(String leaderName) {
        this.leaderName = leaderName;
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
}
