package com.bootfather.core.system.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 角色实体（{@code bf_iam_role}，携带行级数据权限级别定义）。
 */
@TableName("bf_iam_role")
public class IamRoleEntity extends AuditableEntity {

    /** 角色唯一编码（如 SUPER_ADMIN / DEPT_MANAGER / STAFF_MEMBER）。 */
    private String roleCode;

    /** 角色显示名称。 */
    private String roleName;

    /** 行级数据权限级别（ALL / DEPT_AND_CHILDREN / DEPT_ONLY / SELF_ONLY）。 */
    private String dataScope;

    /** 角色状态（ACTIVE / DISABLED）。 */
    private String status;

    /** 角色职责描述。 */
    private String description;

    public String getRoleCode() {
        return roleCode;
    }

    public void setRoleCode(String roleCode) {
        this.roleCode = roleCode;
    }

    public String getRoleName() {
        return roleName;
    }

    public void setRoleName(String roleName) {
        this.roleName = roleName;
    }

    public String getDataScope() {
        return dataScope;
    }

    public void setDataScope(String dataScope) {
        this.dataScope = dataScope;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }
}
