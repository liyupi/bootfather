package com.bootfather.core.tenant.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.LocalDateTime;

/**
 * 平台多租户主档实体（对应全局共享表 {@code bf_tenant_account}，豁免租户行级过滤）。
 *
 * <p>主键值 {@code id} 即为各业务表中的 {@code tenant_id}（其中 {@code 0} 保留为平台默认租户）。</p>
 */
@TableName("bf_tenant_account")
public class TenantAccountEntity {

    /** 租户主键 ID（同时作为业务表 {@code tenant_id}）。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户唯一编码（如 PLATFORM / ACME / GLOBEX）。 */
    private String tenantCode;

    /** 租户显示名称。 */
    private String tenantName;

    /** 租户联系人姓名。 */
    private String contactName;

    /** 租户联系电话。 */
    private String contactPhone;

    /** 租户状态（ACTIVE / SUSPENDED / EXPIRED）。 */
    private String status;

    /** 套餐档位（STANDARD / PRO / ENTERPRISE）。 */
    private String packageTier;

    /** 绑定的功能菜单套餐主键（对应 {@code bf_tenant_package.id}，可为空表示不限套餐）。 */
    private Long packageId;

    /** 允许创建的最大账号配额。 */
    private Integer maxUsers;

    /** 租户授权到期时间（为空表示永不过期）。 */
    private LocalDateTime expireAt;

    /** 创建时间。 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    /** 创建人账号。 */
    @TableField(fill = FieldFill.INSERT)
    private String createdBy;

    /** 最后更新时间。 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    /** 最后更新人账号。 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedBy;

    /** 逻辑删除标记（0=正常，1=已删除）。 */
    @TableLogic(value = "0", delval = "1")
    @TableField(fill = FieldFill.INSERT)
    private Integer deleted;

    /** 乐观锁版本号。 */
    @Version
    @TableField(fill = FieldFill.INSERT)
    private Integer version;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTenantCode() {
        return tenantCode;
    }

    public void setTenantCode(String tenantCode) {
        this.tenantCode = tenantCode;
    }

    public String getTenantName() {
        return tenantName;
    }

    public void setTenantName(String tenantName) {
        this.tenantName = tenantName;
    }

    public String getContactName() {
        return contactName;
    }

    public void setContactName(String contactName) {
        this.contactName = contactName;
    }

    public String getContactPhone() {
        return contactPhone;
    }

    public void setContactPhone(String contactPhone) {
        this.contactPhone = contactPhone;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getPackageTier() {
        return packageTier;
    }

    public void setPackageTier(String packageTier) {
        this.packageTier = packageTier;
    }

    public Long getPackageId() {
        return packageId;
    }

    public void setPackageId(Long packageId) {
        this.packageId = packageId;
    }

    public Integer getMaxUsers() {
        return maxUsers;
    }

    public void setMaxUsers(Integer maxUsers) {
        this.maxUsers = maxUsers;
    }

    public LocalDateTime getExpireAt() {
        return expireAt;
    }

    public void setExpireAt(LocalDateTime expireAt) {
        this.expireAt = expireAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }
}
