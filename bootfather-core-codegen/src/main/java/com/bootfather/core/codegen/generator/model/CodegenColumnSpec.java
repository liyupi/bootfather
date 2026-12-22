package com.bootfather.core.codegen.generator.model;

import java.util.List;

/**
 * 代码生成器单字段映射规格（同时携带 Java 类型、MySQL 8 / PostgreSQL 双原生 SQL 类型、前端控件与字典绑定映射）。
 *
 * @param columnName    数据库列名（snake_case）
 * @param fieldName     Java / TypeScript 属性名（camelCase）
 * @param javaType      Java 简单类名（如 {@code String / Integer / Long / BigDecimal / Boolean / LocalDate / LocalDateTime}）
 * @param sqlTypeMysql  MySQL 8 字段类型定义（如 {@code VARCHAR(128) / INT / DECIMAL(14,2)}）
 * @param sqlTypePg     PostgreSQL 17 字段类型定义（如 {@code VARCHAR(128) / INTEGER / NUMERIC(14,2)}）
 * @param label         中英文展示标题
 * @param required      是否必填（影响 DDL {@code NOT NULL} 与 Controller 校验注解）
 * @param searchable    是否参与列表关键字模糊检索
 * @param listVisible   是否在前端列表表格展示
 * @param formComponent 前端表单组件类型（{@code INPUT / TEXTAREA / NUMBER / SELECT / DATE / DATETIME / SWITCH}）
 * @param dictType      可选系统字典类型编码（非空时前端自动生成 {@code <DictTag>} 与 {@code <DictSelect>}）
 * @param options       可选下拉静态选项列表（{@code SELECT} 且未绑定字典时渲染为 {@code <el-option>}）
 */
public record CodegenColumnSpec(
        String columnName,
        String fieldName,
        String javaType,
        String sqlTypeMysql,
        String sqlTypePg,
        String label,
        boolean required,
        boolean searchable,
        boolean listVisible,
        String formComponent,
        String dictType,
        List<String> options
) {
    public CodegenColumnSpec(String columnName,
                             String fieldName,
                             String javaType,
                             String sqlTypeMysql,
                             String sqlTypePg,
                             String label,
                             boolean required,
                             boolean searchable,
                             boolean listVisible,
                             String formComponent) {
        this(columnName, fieldName, javaType, sqlTypeMysql, sqlTypePg, label,
                required, searchable, listVisible, formComponent, null, List.of());
    }
}
