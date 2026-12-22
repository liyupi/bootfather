package com.bootfather.core.codegen.form.model;

import java.util.List;
import java.util.Set;

/**
 * 动态表单单字段 JSON Schema 规格定义。
 *
 * @param fieldKey     字段唯一键（驼峰或下划线标识符）
 * @param label        前端展示标签
 * @param fieldType    字段类型（{@code TEXT / TEXTAREA / NUMBER / SELECT / DATE / SWITCH / EMAIL / PHONE}）
 * @param required     是否必填
 * @param placeholder  输入框占位提示
 * @param defaultValue 默认值（可为字符串、数字或布尔值）
 * @param options      下拉枚举选项（{@code SELECT} 类型使用）
 * @param minLength    文本最小长度
 * @param maxLength    文本最大长度
 * @param min          数值最小值
 * @param max          数值最大值
 * @param pattern      可选自定义正则校验表达式（支持工单号/编码/证件号等格式强校验）
 */
public record FormFieldSpec(
        String fieldKey,
        String label,
        String fieldType,
        boolean required,
        String placeholder,
        Object defaultValue,
        List<String> options,
        Integer minLength,
        Integer maxLength,
        Double min,
        Double max,
        String pattern
) {

    public FormFieldSpec(String fieldKey,
                         String label,
                         String fieldType,
                         boolean required,
                         String placeholder,
                         Object defaultValue,
                         List<String> options,
                         Integer minLength,
                         Integer maxLength,
                         Double min,
                         Double max) {
        this(fieldKey, label, fieldType, required, placeholder, defaultValue,
                options, minLength, maxLength, min, max, null);
    }

    /** 平台支持的动态表单字段类型白名单。 */
    public static final Set<String> SUPPORTED_TYPES = Set.of(
            "TEXT", "TEXTAREA", "NUMBER", "SELECT", "DATE", "SWITCH", "EMAIL", "PHONE"
    );
}
