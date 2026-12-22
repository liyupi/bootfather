package com.bootfather.core.codegen.generator.model;

import java.util.List;

/**
 * 代码生成蓝图起草/渲染统一领域契约（同时提供结构化 {@code columns} 与序列化 {@code columnsJson}）。
 *
 * @param blueprintCode    蓝图唯一编码
 * @param moduleName       所属模块名（小写字母，如 {@code asset}）
 * @param packageName      Java 根包名（如 {@code com.bootfather.biz.asset}）
 * @param entityName       Java 领域实体大驼峰名称（如 {@code AssetRequisition}）
 * @param tableName        数据库物理表名（如 {@code bf_biz_asset_requisition}）
 * @param businessTitle    中文或英文业务标题
 * @param permissionPrefix Sa-Token 权限码前缀（如 {@code asset:requisition}）
 * @param author           源码作者署名
 * @param columns          有序字段映射集合
 * @param columnsJson      序列化后的字段 JSON 字符串
 * @param status           蓝图状态（{@code ACTIVE / DRAFT}）
 * @param templateType     模板类型（{@code CRUD} 默认标准增删改查 / {@code TREE} 树形层级表 / {@code MASTER_DETAIL} 主子表）
 * @param parentMenuId     生成权限 SQL 挂载的父菜单 ID（默认 {@code 0L} 挂载至顶级导航）
 */
public record CodegenBlueprintDraft(
        String blueprintCode,
        String moduleName,
        String packageName,
        String entityName,
        String tableName,
        String businessTitle,
        String permissionPrefix,
        String author,
        List<CodegenColumnSpec> columns,
        String columnsJson,
        String status,
        String templateType,
        Long parentMenuId
) {
    public CodegenBlueprintDraft(String blueprintCode,
                                 String moduleName,
                                 String packageName,
                                 String entityName,
                                 String tableName,
                                 String businessTitle,
                                 String permissionPrefix,
                                 String author,
                                 List<CodegenColumnSpec> columns,
                                 String columnsJson,
                                 String status) {
        this(blueprintCode, moduleName, packageName, entityName, tableName, businessTitle,
                permissionPrefix, author, columns, columnsJson, status, "CRUD", 0L);
    }
}
