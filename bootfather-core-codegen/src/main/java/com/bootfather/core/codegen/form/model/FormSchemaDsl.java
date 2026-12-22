package com.bootfather.core.codegen.form.model;

import java.util.List;

/**
 * 轻量化 JSON Schema 动态表单领域 DSL 契约（可被前端动态表单渲染器直接驱动，也可由自然语言解析生成）。
 *
 * @param formCode    表单唯一编码（kebab-case 或 snake_case）
 * @param formName    表单展示名称
 * @param description 业务用途说明
 * @param fields      有序字段规格集合
 */
public record FormSchemaDsl(
        String formCode,
        String formName,
        String description,
        List<FormFieldSpec> fields
) {
}
