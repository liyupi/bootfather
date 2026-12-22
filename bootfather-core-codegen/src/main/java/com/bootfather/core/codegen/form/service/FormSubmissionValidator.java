package com.bootfather.core.codegen.form.service;

import com.bootfather.core.codegen.form.model.FormFieldSpec;
import com.bootfather.core.codegen.form.model.FormSchemaDsl;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.springframework.stereotype.Component;

/**
 * 动态表单 Schema 与提交数据强校验器。
 *
 * <p>严格校验必填项、字符串长度上下限、数值范围、枚举选项白名单、日期格式、布尔开关、
 * 电子邮箱、手机号/固话以及自定义正则 {@code pattern}（含语法检查与步数上限防 ReDoS），
 * 任何违例均抛出 {@link StandardErrorCode#VALIDATION_FAILED}（HTTP 400 / B0101）。</p>
 */
@Component
public class FormSubmissionValidator {

    private static final int MAX_PATTERN_LENGTH = 256;
    private static final int MAX_REGEX_STEPS = 50_000;
    private static final long MAX_REGEX_NANOS = 100_000_000L;
    private static final Pattern FIELD_KEY_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]{0,63}$");
    private static final Pattern NESTED_QUANTIFIER_PATTERN = Pattern.compile("\\([^()]*[+*][^()]*\\)[+*?{]");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "^(?:1[3-9]\\d{9}|\\+[1-9]\\d{7,14}|0\\d{2,3}-?\\d{7,8})$");
    private static final DateTimeFormatter SPACE_DATETIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 校验动态表单 DSL 结构完整性与字段规范合法性。
     *
     * @param schema 待校验的表单 DSL
     */
    public void validateSchema(FormSchemaDsl schema) {
        if (schema == null) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "表单 Schema 不能为空");
        }
        List<String> errors = new ArrayList<>();
        if (schema.formCode() == null || schema.formCode().isBlank()) {
            errors.add("formCode 不能为空");
        }
        if (schema.formName() == null || schema.formName().isBlank()) {
            errors.add("formName 不能为空");
        }
        if (schema.fields() == null || schema.fields().isEmpty()) {
            errors.add("表单至少需要包含 1 个字段定义");
        } else {
            Set<String> seenKeys = new HashSet<>();
            for (int i = 0; i < schema.fields().size(); i++) {
                FormFieldSpec field = schema.fields().get(i);
                if (field == null) {
                    errors.add("第 " + (i + 1) + " 个字段定义不能为空");
                    continue;
                }
                String key = field.fieldKey() == null ? "" : field.fieldKey().trim();
                if (!FIELD_KEY_PATTERN.matcher(key).matches()) {
                    errors.add("字段键名不合法（仅允许字母开头及字母数字下划线）: " + key);
                } else if (!seenKeys.add(key)) {
                    errors.add("存在重复字段键名: " + key);
                }
                String type = normalizeType(field.fieldType());
                if (!FormFieldSpec.SUPPORTED_TYPES.contains(type)) {
                    errors.add("字段 [" + key + "] 不支持的类型: " + field.fieldType());
                } else if ("SELECT".equals(type)) {
                    boolean hasOption = field.options() != null
                            && field.options().stream().anyMatch(opt -> opt != null && !opt.isBlank());
                    if (!hasOption) {
                        errors.add("下拉单选字段 [" + key + "] 必须至少配置 1 个有效选项 options");
                    }
                }
                if (field.minLength() != null && field.maxLength() != null
                        && field.minLength() > field.maxLength()) {
                    errors.add("字段 [" + key + "] minLength 不能大于 maxLength");
                }
                if (field.min() != null && field.max() != null && field.min() > field.max()) {
                    errors.add("字段 [" + key + "] min 不能大于 max");
                }
                if (field.pattern() != null && !field.pattern().isBlank()) {
                    validatePatternSpec(key, field.pattern().trim(), errors);
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "表单 Schema 校验未通过: " + String.join("; ", errors));
        }
    }

    /**
     * 按 {@link FormSchemaDsl} 对表单提交的键值字典执行全字段严格校验。
     *
     * @param schema 表单定义 DSL
     * @param data   用户提交的业务数据字典
     */
    public void validateSubmission(FormSchemaDsl schema, Map<String, Object> data) {
        validateSchema(schema);
        Map<String, Object> safeData = data == null ? Map.of() : data;
        List<String> errors = new ArrayList<>();

        for (FormFieldSpec field : schema.fields()) {
            String key = field.fieldKey();
            String label = (field.label() == null || field.label().isBlank()) ? key : field.label();
            Object rawValue = safeData.get(key);

            if (isMissing(rawValue)) {
                if (field.required()) {
                    errors.add(label + "(" + key + ") 为必填项");
                }
                continue;
            }

            String type = normalizeType(field.fieldType());
            switch (type) {
                case "TEXT", "TEXTAREA" -> validateStringLength(field, label, String.valueOf(rawValue), errors);
                case "EMAIL" -> validateEmail(field, label, String.valueOf(rawValue).trim(), errors);
                case "PHONE" -> validatePhone(field, label, String.valueOf(rawValue).trim(), errors);
                case "NUMBER" -> validateNumber(field, label, rawValue, errors);
                case "SELECT" -> validateSelect(field, label, String.valueOf(rawValue).trim(), errors);
                case "DATE" -> validateDate(label, String.valueOf(rawValue).trim(), errors);
                case "SWITCH" -> validateSwitch(label, rawValue, errors);
                default -> errors.add(label + " 字段类型不受支持: " + type);
            }
            if (field.pattern() != null && !field.pattern().isBlank()) {
                validateCustomPattern(field, label, String.valueOf(rawValue), errors);
            }
        }

        if (!errors.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "表单提交校验未通过: " + String.join("; ", errors));
        }
    }

    private void validateStringLength(FormFieldSpec field, String label, String text, List<String> errors) {
        int len = text.length();
        if (field.minLength() != null && len < field.minLength()) {
            errors.add(label + " 长度不能少于 " + field.minLength() + " 个字符");
        }
        if (field.maxLength() != null && len > field.maxLength()) {
            errors.add(label + " 长度不能超过 " + field.maxLength() + " 个字符");
        }
    }

    private void validateEmail(FormFieldSpec field, String label, String email, List<String> errors) {
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            errors.add(label + " 邮箱格式不正确: " + email);
        }
        validateStringLength(field, label, email, errors);
    }

    private void validatePhone(FormFieldSpec field, String label, String phone, List<String> errors) {
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            errors.add(label + " 手机号或联系电话格式不正确: " + phone);
        }
        validateStringLength(field, label, phone, errors);
    }

    private void validateNumber(FormFieldSpec field, String label, Object rawValue, List<String> errors) {
        Double numeric = parseDouble(rawValue);
        if (numeric == null || !Double.isFinite(numeric)) {
            errors.add(label + " 必须为有效数值");
            return;
        }
        if (field.min() != null && numeric < field.min()) {
            errors.add(label + " 不能小于 " + formatBound(field.min()));
        }
        if (field.max() != null && numeric > field.max()) {
            errors.add(label + " 不能大于 " + formatBound(field.max()));
        }
    }

    private void validateSelect(FormFieldSpec field, String label, String value, List<String> errors) {
        List<String> options = field.options();
        if (options != null && !options.isEmpty() && !options.contains(value)) {
            errors.add(label + " 取值必须在允许选项 " + options + " 内");
        }
    }

    private void validateDate(String label, String value, List<String> errors) {
        if (isValidDate(value)) {
            return;
        }
        errors.add(label + " 日期格式无效（期望 yyyy-MM-dd 或 ISO-8601 时间）: " + value);
    }

    private void validateSwitch(String label, Object rawValue, List<String> errors) {
        if (rawValue instanceof Boolean) {
            return;
        }
        if (rawValue instanceof Number num) {
            int intVal = num.intValue();
            if ((intVal == 0 || intVal == 1) && num.doubleValue() == intVal) {
                return;
            }
        }
        String text = String.valueOf(rawValue).trim().toLowerCase(Locale.ROOT);
        if ("true".equals(text) || "false".equals(text) || "0".equals(text) || "1".equals(text)) {
            return;
        }
        errors.add(label + " 必须为布尔开关值（true/false）");
    }

    private boolean isValidDate(String value) {
        try {
            LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException ignored) {
            // Try datetime formats next
        }
        try {
            LocalDateTime.parse(value);
            return true;
        } catch (DateTimeParseException ignored) {
            // Try space-separated datetime
        }
        try {
            LocalDateTime.parse(value, SPACE_DATETIME_FORMATTER);
            return true;
        } catch (DateTimeParseException ignored) {
            // Try ISO instant
        }
        try {
            Instant.parse(value);
            return true;
        } catch (DateTimeParseException ignored) {
            return false;
        }
    }

    private Double parseDouble(Object rawValue) {
        if (rawValue instanceof Number num) {
            return num.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(rawValue).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private boolean isMissing(Object rawValue) {
        if (rawValue == null) {
            return true;
        }
        return rawValue instanceof String str && str.isBlank();
    }

    private String normalizeType(String rawType) {
        return rawType == null ? "" : rawType.trim().toUpperCase(Locale.ROOT);
    }

    private String formatBound(Double bound) {
        if (bound == Math.rint(bound)) {
            return String.valueOf(bound.longValue());
        }
        return String.valueOf(bound);
    }

    private void validatePatternSpec(String key, String regex, List<String> errors) {
        if (regex.length() > MAX_PATTERN_LENGTH) {
            errors.add("字段 [" + key + "] 正则表达式长度不能超过 " + MAX_PATTERN_LENGTH + " 个字符");
            return;
        }
        if (NESTED_QUANTIFIER_PATTERN.matcher(regex).find()) {
            errors.add("字段 [" + key + "] 正则表达式存在潜在灾难性回溯（ReDoS 风险），请简化嵌套量词");
            return;
        }
        try {
            Pattern.compile(regex);
        } catch (PatternSyntaxException ex) {
            errors.add("字段 [" + key + "] 正则表达式语法非法: " + ex.getDescription());
        }
    }

    private void validateCustomPattern(FormFieldSpec field, String label, String value, List<String> errors) {
        String regex = field.pattern().trim();
        try {
            Pattern compiled = Pattern.compile(regex);
            BoundedCharSequence bounded = new BoundedCharSequence(value, MAX_REGEX_STEPS,
                    System.nanoTime() + MAX_REGEX_NANOS);
            if (!compiled.matcher(bounded).matches()) {
                errors.add(label + " 格式不符合正则表达式规则 (" + regex + ")");
            }
        } catch (RegexBudgetExceededException ex) {
            errors.add(label + " 正则校验超时，已触发安全熔断");
        } catch (PatternSyntaxException ex) {
            errors.add(label + " 正则表达式语法非法: " + ex.getDescription());
        }
    }

    /**
     * 带字符访问步数与耗时上限的安全 {@link CharSequence} 包装器，防止恶意输入与复杂正则触发 ReDoS 线程阻塞。
     */
    private static final class BoundedCharSequence implements CharSequence {

        private final CharSequence delegate;
        private final int maxSteps;
        private final long deadlineNanos;
        private int steps;

        private BoundedCharSequence(CharSequence delegate, int maxSteps, long deadlineNanos) {
            this.delegate = delegate;
            this.maxSteps = maxSteps;
            this.deadlineNanos = deadlineNanos;
        }

        @Override
        public int length() {
            return delegate.length();
        }

        @Override
        public char charAt(int index) {
            steps++;
            if (steps > maxSteps || ((steps & 255) == 0 && System.nanoTime() > deadlineNanos)) {
                throw new RegexBudgetExceededException();
            }
            return delegate.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new BoundedCharSequence(delegate.subSequence(start, end), maxSteps - steps, deadlineNanos);
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }

    private static final class RegexBudgetExceededException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
