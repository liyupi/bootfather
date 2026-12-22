package com.bootfather.module.chatbi.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * ChatBI 数据源表级与列级访问白名单策略实体（对应表 {@code bf_chatbi_datasource_policy}）。
 *
 * <p>通过角色白名单、允许列集合与敏感禁用列集合三重门禁，严格约束自然语言问数可访问的数据边界。</p>
 */
@TableName("bf_chatbi_datasource_policy")
public class ChatBiPolicyEntity extends AuditableEntity {

    /** 授权物理表名（统一小写存储，例如 {@code bf_ai_usage_ledger}）。 */
    private String tableName;

    /** 业务展示别名（如“AI Token 用量账本”）。 */
    private String tableAlias;

    /** 允许查询的角色编码列表（CSV 逗号分隔；为空或 {@code *} 表示所有已登录角色可读）。 */
    private String allowedRoles;

    /** 允许查询的字段列白名单（CSV 逗号分隔；为空或 {@code *} 表示除禁用列外的全部字段）。 */
    private String allowedColumns;

    /** 严禁查询的敏感字段列黑名单（CSV 逗号分隔，如 {@code password_hash,phone_encrypted,api_key_encrypted}）。 */
    private String deniedColumns;

    /** 业务语义说明（用于自然语言问数提示词与人工治理）。 */
    private String description;

    /** 是否启用策略（1=启用，0=停用）。 */
    private Integer enabled;

    public String getTableName() {
        return tableName;
    }

    public void setTableName(String tableName) {
        this.tableName = tableName;
    }

    public String getTableAlias() {
        return tableAlias;
    }

    public void setTableAlias(String tableAlias) {
        this.tableAlias = tableAlias;
    }

    public String getAllowedRoles() {
        return allowedRoles;
    }

    public void setAllowedRoles(String allowedRoles) {
        this.allowedRoles = allowedRoles;
    }

    public String getAllowedColumns() {
        return allowedColumns;
    }

    public void setAllowedColumns(String allowedColumns) {
        this.allowedColumns = allowedColumns;
    }

    public String getDeniedColumns() {
        return deniedColumns;
    }

    public void setDeniedColumns(String deniedColumns) {
        this.deniedColumns = deniedColumns;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
    }
}
