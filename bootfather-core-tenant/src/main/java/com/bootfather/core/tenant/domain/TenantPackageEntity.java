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
 * SaaS 多租户功能菜单套餐实体（对应全局共享表 {@code bf_tenant_package}，豁免租户行级过滤）。
 */
@TableName("bf_tenant_package")
public class TenantPackageEntity {

    /** 套餐主键 ID。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 套餐唯一编码（如 ENTERPRISE_ALL / STANDARD_AI / TRIAL_STARTER）。 */
    private String packageCode;

    /** 套餐显示名称。 */
    private String packageName;

    /** 套餐允许的权限/菜单 ID 数组 JSON（如 {@code [300,301,302]}）。 */
    private String permissionIdsJson;

    /** 套餐默认允许的最大用户席位数。 */
    private Integer maxUsersDefault;

    /** 套餐状态（ACTIVE / DISABLED）。 */
    private String status;

    /** 套餐说明备注。 */
    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT)
    private String createdBy;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedBy;

    @TableLogic(value = "0", delval = "1")
    @TableField(fill = FieldFill.INSERT)
    private Integer deleted;

    @Version
    @TableField(fill = FieldFill.INSERT)
    private Integer version;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getPackageCode() {
        return packageCode;
    }

    public void setPackageCode(String packageCode) {
        this.packageCode = packageCode;
    }

    public String getPackageName() {
        return packageName;
    }

    public void setPackageName(String packageName) {
        this.packageName = packageName;
    }

    public String getPermissionIdsJson() {
        return permissionIdsJson;
    }

    public void setPermissionIdsJson(String permissionIdsJson) {
        this.permissionIdsJson = permissionIdsJson;
    }

    public Integer getMaxUsersDefault() {
        return maxUsersDefault;
    }

    public void setMaxUsersDefault(Integer maxUsersDefault) {
        this.maxUsersDefault = maxUsersDefault;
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
