package com.bootfather.core.system.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 平台用户实体（{@code bf_iam_user}，手机号采用国密 SM4 密文存储）。
 */
@TableName("bf_iam_user")
public class IamUserEntity extends AuditableEntity {

    /** 登录账号（同租户下唯一）。 */
    private String username;

    /** SM3 加盐拉伸口令哈希。 */
    private String passwordHash;

    /** 用户展示姓名。 */
    private String displayName;

    /** 企业邮箱。 */
    private String email;

    /** 国密 SM4-CBC 加密后的手机号密文。 */
    private String phoneEncrypted;

    /** 所属部门主键。 */
    private Long departmentId;

    /** 账号状态（ACTIVE / DISABLED）。 */
    private String status;

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhoneEncrypted() {
        return phoneEncrypted;
    }

    public void setPhoneEncrypted(String phoneEncrypted) {
        this.phoneEncrypted = phoneEncrypted;
    }

    public Long getDepartmentId() {
        return departmentId;
    }

    public void setDepartmentId(Long departmentId) {
        this.departmentId = departmentId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
