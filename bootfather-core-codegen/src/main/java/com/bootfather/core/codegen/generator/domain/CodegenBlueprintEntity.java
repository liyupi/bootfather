package com.bootfather.core.codegen.generator.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.bootfather.core.framework.persistence.AuditableEntity;

/**
 * 全栈代码生成蓝图持久化实体（映射 {@code bf_codegen_blueprint}，100% 净室原创命名）。
 */
@TableName("bf_codegen_blueprint")
public class CodegenBlueprintEntity extends AuditableEntity {

    /** 蓝图租户内唯一编码。 */
    private String blueprintCode;

    /** 业务模块简称（用于 REST 路由与前端目录，如 {@code asset}）。 */
    private String moduleName;

    /** Java 目标根包名（如 {@code com.bootfather.biz.asset}）。 */
    private String packageName;

    /** Java 领域实体 PascalCase 名称（如 {@code AssetRequisition}）。 */
    private String entityName;

    /** 物理表名（如 {@code bf_biz_asset_requisition}）。 */
    private String tableName;

    /** 业务中文或英文标题。 */
    private String businessTitle;

    /** Sa-Token 权限码前缀（如 {@code asset:requisition}）。 */
    private String permissionPrefix;

    /** 作者署名。 */
    private String author;

    /** 序列化后的 {@code List<CodegenColumnSpec>} JSON 字符串。 */
    private String columnsJson;

    /** 蓝图状态（ACTIVE / DRAFT / DISABLED）。 */
    private String status;

    public String getBlueprintCode() {
        return blueprintCode;
    }

    public void setBlueprintCode(String blueprintCode) {
        this.blueprintCode = blueprintCode;
    }

    public String getModuleName() {
        return moduleName;
    }

    public void setModuleName(String moduleName) {
        this.moduleName = moduleName;
    }

    public String getPackageName() {
        return packageName;
    }

    public void setPackageName(String packageName) {
        this.packageName = packageName;
    }

    public String getEntityName() {
        return entityName;
    }

    public void setEntityName(String entityName) {
        this.entityName = entityName;
    }

    public String getTableName() {
        return tableName;
    }

    public void setTableName(String tableName) {
        this.tableName = tableName;
    }

    public String getBusinessTitle() {
        return businessTitle;
    }

    public void setBusinessTitle(String businessTitle) {
        this.businessTitle = businessTitle;
    }

    public String getPermissionPrefix() {
        return permissionPrefix;
    }

    public void setPermissionPrefix(String permissionPrefix) {
        this.permissionPrefix = permissionPrefix;
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = author;
    }

    public String getColumnsJson() {
        return columnsJson;
    }

    public void setColumnsJson(String columnsJson) {
        this.columnsJson = columnsJson;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
