package com.bootfather.core.codegen.form.service;

import com.bootfather.core.ai.service.AiGatewayService;
import com.bootfather.core.ai.service.AiProviderService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.codegen.form.model.FormFieldSpec;
import com.bootfather.core.codegen.form.model.FormSchemaDsl;
import com.bootfather.core.codegen.generator.model.CodegenBlueprintDraft;
import com.bootfather.core.codegen.generator.model.CodegenColumnSpec;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 自然语言到动态表单 DSL / 全栈代码蓝图的双引擎解析器。
 *
 * <p>运行策略：若当前租户已启用真实的非 {@code OFFLINE_MOCK} 大模型提供方，则优先通过
 * {@link AiGatewayService} 经护栏审计后生成结构化 JSON；当处于默认零密钥 {@code OFFLINE_MOCK}
 * 环境或模型返回格式不合规时，自动降级至高准确度中英双语确定性规则引擎，确保零外呼也能稳定产出。</p>
 */
@Component
public class NaturalLanguageSchemaParser {

    private static final Logger log = LoggerFactory.getLogger(NaturalLanguageSchemaParser.class);

    private static final Pattern PARENS_HINT_PATTERN = Pattern.compile("[（(]([^）)]+)[）)]");
    private static final Pattern NUMBER_RANGE_PATTERN = Pattern.compile(
            "(-?\\d+(?:\\.\\d+)?)\\s*(?:-|~|至|到)\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern FIELD_INTRO_PATTERN = Pattern.compile(
            "(?:包含|包括|字段有|字段包括|字段为|字段|需要|录入|填写|with\\s+fields|including|fields\\s*[:：])\\s*[:：]?\\s*(.+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ASCII_WORD_PATTERN = Pattern.compile("[A-Za-z][A-Za-z0-9]{1,24}");
    private static final Pattern SAFE_IDENTIFIER_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*$");

    private static final Map<String, String> ZH_DOMAIN_GLOSSARY = buildDomainGlossary();
    private static final Map<String, String> ZH_FIELD_GLOSSARY = buildFieldGlossary();
    private static final Set<String> JAVA_RESERVED_WORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "record", "var"
    );

    private final AiGatewayService aiGatewayService;
    private final AiProviderService aiProviderService;
    private final FormSubmissionValidator validator;
    private final ObjectMapper objectMapper;

    @Autowired
    public NaturalLanguageSchemaParser(ObjectProvider<AiGatewayService> aiGatewayServiceProvider,
                                       ObjectProvider<AiProviderService> aiProviderServiceProvider,
                                       FormSubmissionValidator validator,
                                       ObjectMapper objectMapper) {
        this.aiGatewayService = aiGatewayServiceProvider.getIfAvailable();
        this.aiProviderService = aiProviderServiceProvider.getIfAvailable();
        this.validator = validator;
        this.objectMapper = objectMapper;
    }

    /**
     * 供纯单元测试直接实例化的轻量构造器（不依赖 Spring 容器与外部模型网关）。
     *
     * @param validator    表单校验器
     * @param objectMapper Jackson 3 序列化器
     */
    public NaturalLanguageSchemaParser(FormSubmissionValidator validator, ObjectMapper objectMapper) {
        this.aiGatewayService = null;
        this.aiProviderService = null;
        this.validator = validator;
        this.objectMapper = objectMapper;
    }

    /**
     * 将自然语言需求解析为可直接保存与渲染的标准 {@link FormSchemaDsl}。
     *
     * @param requirement  自然语言需求描述
     * @param explicitCode 可选显式表单编码
     * @param explicitName 可选显式表单名称
     * @param providerCode 可选模型提供方编码
     * @param modelName    可选模型名称
     * @param subject      当前操作主体（可为空）
     * @return 合规的动态表单 DSL
     */
    public FormSchemaDsl parseToFormSchema(String requirement,
                                           String explicitCode,
                                           String explicitName,
                                           String providerCode,
                                           String modelName,
                                           AuthSubject subject) {
        String trimmed = requireNonBlank(requirement, "自然语言需求描述 requirement 不能为空");

        if (canUseRealLlm(providerCode, subject)) {
            FormSchemaDsl llmResult = tryGenerateFormWithLlm(
                    trimmed, explicitCode, explicitName, providerCode, modelName, subject);
            if (llmResult != null) {
                return llmResult;
            }
        }
        return parseFormDeterministically(trimmed, explicitCode, explicitName);
    }

    /**
     * 将自然语言需求解析为可直接预览、保存与生成全栈代码的 {@link CodegenBlueprintDraft}。
     *
     * @param requirement         自然语言业务模块描述
     * @param explicitModuleName  可选显式模块名
     * @param explicitPackageName 可选显式 Java 包名
     * @param providerCode        可选模型提供方编码
     * @param subject             当前操作主体（可为空）
     * @return 合规的代码生成蓝图草稿
     */
    public CodegenBlueprintDraft parseToCodegenBlueprint(String requirement,
                                                         String explicitModuleName,
                                                         String explicitPackageName,
                                                         String providerCode,
                                                         AuthSubject subject) {
        String trimmed = requireNonBlank(requirement, "自然语言模块需求 requirement 不能为空");
        FormSchemaDsl dsl = parseToFormSchema(trimmed, null, null, providerCode, null, subject);

        String baseSlug = sanitizeKebab(dsl.formCode());
        String[] slugParts = baseSlug.split("-");
        String moduleName = resolveModuleName(explicitModuleName, slugParts);
        String packageName = resolvePackageName(explicitPackageName, moduleName);
        String entityName = toPascalCase(baseSlug);
        String tableName = "bf_biz_" + baseSlug.replace('-', '_');
        if (tableName.length() > 60) {
            tableName = tableName.substring(0, 60).replaceAll("_+$", "");
        }
        String businessTitle = cleanBusinessTitle(dsl.formName());
        String shortEntityKey = slugParts.length > 1
                ? slugParts[slugParts.length - 1]
                : baseSlug.replace("-", "");
        String permissionPrefix = moduleName + ":" + shortEntityKey;

        List<CodegenColumnSpec> columns = mapFieldsToColumns(dsl.fields());
        String columnsJson = serializeQuietly(columns);

        return new CodegenBlueprintDraft(
                baseSlug,
                moduleName,
                packageName,
                entityName,
                tableName,
                businessTitle,
                permissionPrefix,
                "BootFather Codegen",
                columns,
                columnsJson,
                "ACTIVE"
        );
    }

    /**
     * 确定性中英双语自然语言表单 DSL 解析器（零外呼、毫秒级、结果稳定可测）。
     *
     * @param requirement  自然语言需求
     * @param explicitCode 可选覆盖表单编码
     * @param explicitName 可选覆盖表单名称
     * @return 标准化 {@link FormSchemaDsl}
     */
    public FormSchemaDsl parseFormDeterministically(String requirement, String explicitCode, String explicitName) {
        String cleaned = requirement.trim();
        String formName = (explicitName != null && !explicitName.isBlank())
                ? explicitName.trim()
                : extractFormName(cleaned);
        String formCode = (explicitCode != null && !explicitCode.isBlank())
                ? sanitizeKebab(explicitCode)
                : deriveSlug(formName, cleaned);

        List<String> rawFieldSegments = extractFieldSegments(cleaned);
        List<FormFieldSpec> fields = new ArrayList<>();
        Set<String> usedKeys = new HashSet<>();

        for (String segment : rawFieldSegments) {
            FormFieldSpec parsed = parseSingleFieldSegment(segment, usedKeys);
            if (parsed != null) {
                fields.add(parsed);
            }
        }

        // 若用户输入极短未显式枚举字段，则补充最常用企业表单基线字段，保证表单立即可用
        if (fields.size() < 2) {
            addFallbackFieldIfAbsent(fields, usedKeys, new FormFieldSpec(
                    "title", "申请标题", "TEXT", true, "请输入标题", null, null, 2, 128, null, null));
            addFallbackFieldIfAbsent(fields, usedKeys, new FormFieldSpec(
                    "category", "业务类别", "SELECT", true, "请选择类别", "标准",
                    List.of("标准", "加急", "专项"), null, null, null, null));
            addFallbackFieldIfAbsent(fields, usedKeys, new FormFieldSpec(
                    "contactPhone", "联系电话", "PHONE", true, "请输入 11 位手机号", null, null, null, 20, null, null));
            addFallbackFieldIfAbsent(fields, usedKeys, new FormFieldSpec(
                    "remark", "备注说明", "TEXTAREA", false, "可填写补充说明", null, null, null, 500, null, null));
        }

        String description = "基于自然语言需求自动生成：" + (cleaned.length() > 220 ? cleaned.substring(0, 220) : cleaned);
        return new FormSchemaDsl(formCode, formName, description, List.copyOf(fields));
    }

    private boolean canUseRealLlm(String requestedProviderCode, AuthSubject subject) {
        if (aiGatewayService == null || aiProviderService == null || subject == null) {
            return false;
        }
        try {
            List<AiProviderService.AiModelOption> enabled = aiProviderService.listEnabledModelOptions();
            if (requestedProviderCode != null && !requestedProviderCode.isBlank()) {
                return enabled.stream().anyMatch(opt ->
                        requestedProviderCode.trim().equalsIgnoreCase(opt.providerCode())
                                && !"OFFLINE_MOCK".equalsIgnoreCase(opt.providerType()));
            }
            return enabled.stream().anyMatch(opt -> !"OFFLINE_MOCK".equalsIgnoreCase(opt.providerType()));
        } catch (Exception ex) {
            log.debug("Checking enabled LLM providers failed, using deterministic NL parser: {}", ex.getMessage());
            return false;
        }
    }

    private FormSchemaDsl tryGenerateFormWithLlm(String requirement,
                                                 String explicitCode,
                                                 String explicitName,
                                                 String providerCode,
                                                 String modelName,
                                                 AuthSubject subject) {
        String systemPrompt = """
                You are BootFather Low-Code Schema Architect. Convert the user's business requirement into a single
                strict JSON object matching FormSchemaDsl:
                {"formCode":"kebab-case","formName":"title","description":"desc","fields":[
                  {"fieldKey":"camelCase","label":"Label","fieldType":"TEXT|TEXTAREA|NUMBER|SELECT|DATE|SWITCH|EMAIL|PHONE",
                   "required":true,"placeholder":"...","defaultValue":null,"options":["A","B"],
                   "minLength":null,"maxLength":128,"min":null,"max":null}
                ]}
                Output ONLY raw JSON without markdown fences or extra prose.
                """;
        try {
            AiGatewayService.AiChatReply reply = aiGatewayService.complete(subject,
                    new AiGatewayService.AiChatRequest(null, requirement, systemPrompt,
                            providerCode, modelName, 0.1, 1500));
            String json = extractJsonObject(reply.content());
            if (json == null) {
                return null;
            }
            JsonNode root = objectMapper.readTree(json);
            String code = (explicitCode != null && !explicitCode.isBlank())
                    ? sanitizeKebab(explicitCode)
                    : sanitizeKebab(root.path("formCode").asString(""));
            String name = (explicitName != null && !explicitName.isBlank())
                    ? explicitName.trim()
                    : root.path("formName").asString("").trim();
            String desc = root.path("description").asString("").trim();
            List<FormFieldSpec> fields = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            JsonNode fieldsNode = root.path("fields");
            if (fieldsNode.isArray()) {
                for (JsonNode f : fieldsNode) {
                    String rawType = f.path("fieldType").asString("TEXT").trim().toUpperCase(Locale.ROOT);
                    String type = FormFieldSpec.SUPPORTED_TYPES.contains(rawType) ? rawType : "TEXT";
                    String key = uniqueFieldKey(sanitizeCamelKey(f.path("fieldKey").asString("")), seen);
                    String label = f.path("label").asString(key).trim();
                    List<String> options = null;
                    if (f.has("options") && f.get("options").isArray()) {
                        options = new ArrayList<>();
                        for (JsonNode opt : f.get("options")) {
                            String v = opt.asString("").trim();
                            if (!v.isEmpty()) {
                                options.add(v);
                            }
                        }
                    }
                    fields.add(new FormFieldSpec(
                            key,
                            label.isEmpty() ? key : label,
                            type,
                            f.path("required").asBoolean(false),
                            f.hasNonNull("placeholder") ? f.get("placeholder").asString() : null,
                            extractDefaultValue(f.get("defaultValue")),
                            options,
                            f.hasNonNull("minLength") ? f.get("minLength").asInt() : null,
                            f.hasNonNull("maxLength") ? f.get("maxLength").asInt() : null,
                            f.hasNonNull("min") ? f.get("min").asDouble() : null,
                            f.hasNonNull("max") ? f.get("max").asDouble() : null,
                            f.hasNonNull("pattern") ? f.get("pattern").asString() : null
                    ));
                }
            }
            if (code.isBlank() || name.isBlank() || fields.isEmpty()) {
                return null;
            }
            FormSchemaDsl dsl = new FormSchemaDsl(code, name, desc, List.copyOf(fields));
            validator.validateSchema(dsl);
            return dsl;
        } catch (com.bootfather.core.framework.exception.BootFatherException ex) {
            // 安全护栏拦截（提示词注入/合规阻断）与配额超限必须如实透传，严禁静默降级为确定性解析绕过护栏
            if (com.bootfather.core.framework.api.StandardErrorCode.AI_GUARD_BLOCKED.equals(ex.getErrorCode())
                    || com.bootfather.core.framework.api.StandardErrorCode.AI_QUOTA_EXCEEDED.equals(ex.getErrorCode())) {
                throw ex;
            }
            log.warn("LLM schema generation failed ({}), falling back to deterministic parser", ex.getMessage());
            return null;
        } catch (Exception ex) {
            log.warn("LLM schema generation failed or returned invalid JSON, falling back to deterministic parser: {}",
                    ex.getMessage());
            return null;
        }
    }

    private Object extractDefaultValue(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isFloatingPointNumber()) {
            return node.asDouble();
        }
        return node.asString();
    }

    private String extractJsonObject(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return content.substring(start, end + 1);
    }

    private String extractFormName(String requirement) {
        String head = requirement;
        Matcher introMatcher = FIELD_INTRO_PATTERN.matcher(requirement);
        if (introMatcher.find()) {
            head = requirement.substring(0, introMatcher.start());
        } else {
            int commaIdx = findFirstDelimiter(requirement);
            if (commaIdx > 0) {
                head = requirement.substring(0, commaIdx);
            }
        }
        head = head.replaceAll(
                        "^(?:请|帮我|帮忙|我想|需要|我要)?\\s*(?:设计|创建|生成|制作|新建|构建|开发|做)\\s*(?:一个|一套|一份|张)?\\s*",
                        "")
                .replaceAll("^(?i)(?:please\\s+)?(?:create|design|build|generate)\\s+(?:a|an)?\\s*", "")
                .replaceAll("[，,。；;：:]+$", "")
                .trim();
        if (head.isBlank()) {
            return "自定义业务表单";
        }
        return head.length() > 40 ? head.substring(0, 40).trim() : head;
    }

    private int findFirstDelimiter(String text) {
        int best = -1;
        for (char ch : new char[]{'，', ',', '。', '；', ';', '：', ':'}) {
            int idx = text.indexOf(ch);
            if (idx > 0 && (best < 0 || idx < best)) {
                best = idx;
            }
        }
        return best;
    }

    private List<String> extractFieldSegments(String requirement) {
        String body = requirement;
        Matcher introMatcher = FIELD_INTRO_PATTERN.matcher(requirement);
        if (introMatcher.find()) {
            body = introMatcher.group(1);
        } else {
            int commaIdx = findFirstDelimiter(requirement);
            if (commaIdx > 0 && commaIdx + 1 < requirement.length()) {
                body = requirement.substring(commaIdx + 1);
            }
        }

        // 先按括号外的常见分隔符切分，避免把“状态(草稿/审批中/已完成)”内部拆散
        List<String> primaryChunks = splitOutsideParens(body);
        List<String> result = new ArrayList<>();
        for (String chunk : primaryChunks) {
            String trimmed = chunk.trim()
                    .replaceAll("^(?:字段|包括|包含|以及|还有|和|与|and)\\s*", "")
                    .replaceAll("[。.;；]+$", "")
                    .trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            // 处理末尾常见连接词，如 “是否加急和备注说明” 或 “日期以及备注”
            List<String> subChunks = splitByConjunctionOutsideParens(trimmed);
            for (String sub : subChunks) {
                String cleanSub = sub.trim().replaceAll("^[等以及和与]+$", "").trim();
                if (!cleanSub.isEmpty() && cleanSub.length() <= 60) {
                    result.add(cleanSub);
                }
            }
        }
        return result;
    }

    private List<String> splitOutsideParens(String text) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '(' || ch == '（' || ch == '[') {
                depth++;
                current.append(ch);
            } else if (ch == ')' || ch == '）' || ch == ']') {
                depth = Math.max(0, depth - 1);
                current.append(ch);
            } else if (depth == 0 && (ch == '、' || ch == '，' || ch == ',' || ch == '；' || ch == ';' || ch == '\n')) {
                if (!current.isEmpty()) {
                    parts.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(ch);
            }
        }
        if (!current.isEmpty()) {
            parts.add(current.toString());
        }
        return parts;
    }

    private List<String> splitByConjunctionOutsideParens(String segment) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        int len = segment.length();
        for (int i = 0; i < len; i++) {
            char ch = segment.charAt(i);
            if (ch == '(' || ch == '（') {
                depth++;
                continue;
            }
            if (ch == ')' || ch == '）') {
                depth = Math.max(0, depth - 1);
                continue;
            }
            if (depth == 0) {
                if (segment.startsWith("以及", i) && i > start && i + 2 < len) {
                    parts.add(segment.substring(start, i));
                    start = i + 2;
                    i++;
                } else if ((ch == '和' || ch == '与') && i > start && i + 1 < len) {
                    parts.add(segment.substring(start, i));
                    start = i + 1;
                } else if (i > start && i + 5 < len
                        && segment.regionMatches(true, i, " and ", 0, 5)) {
                    parts.add(segment.substring(start, i));
                    start = i + 5;
                    i += 4;
                }
            }
        }
        if (start < len) {
            parts.add(segment.substring(start));
        }
        return parts;
    }

    private FormFieldSpec parseSingleFieldSegment(String rawSegment, Set<String> usedKeys) {
        String hintText = null;
        Matcher parens = PARENS_HINT_PATTERN.matcher(rawSegment);
        if (parens.find()) {
            hintText = parens.group(1).trim();
        }
        String label = PARENS_HINT_PATTERN.matcher(rawSegment).replaceAll("")
                .replaceAll("(?:必填|选填|可选|非必填)", "")
                .replaceAll("(?i)\\b(?:required|optional)\\b", "")
                .replaceAll("^[的字段为:：\\s]+|[等:：\\s]+$", "")
                .trim();
        if (label.isEmpty()) {
            return null;
        }

        String lower = label.toLowerCase(Locale.ROOT);
        boolean explicitlyOptional = rawSegment.contains("选填") || rawSegment.contains("可选")
                || rawSegment.contains("非必填") || rawSegment.toLowerCase(Locale.ROOT).contains("optional");
        boolean explicitlyRequired = rawSegment.contains("必填")
                || rawSegment.toLowerCase(Locale.ROOT).contains("required");

        List<String> extractedOptions = extractOptionsFromHint(hintText);
        double[] numberBounds = extractNumberBounds(hintText);

        String fieldType = inferFieldType(label, lower, extractedOptions, numberBounds);
        boolean required = resolveRequired(fieldType, lower, explicitlyRequired, explicitlyOptional);
        String fieldKey = uniqueFieldKey(deriveFieldKey(label, fieldType), usedKeys);

        String placeholder = buildPlaceholder(label, fieldType);
        Object defaultValue = "SWITCH".equals(fieldType) ? Boolean.FALSE : null;
        List<String> options = null;
        Integer minLength = null;
        Integer maxLength = null;
        Double min = null;
        Double max = null;

        switch (fieldType) {
            case "SELECT" -> {
                options = !extractedOptions.isEmpty() ? extractedOptions : defaultSelectOptions(label, lower);
                if (!options.isEmpty()) {
                    defaultValue = options.get(0);
                }
            }
            case "NUMBER" -> {
                if (numberBounds != null) {
                    min = numberBounds[0];
                    max = numberBounds[1];
                } else if (isAmountLike(label, lower)) {
                    min = 0.0;
                    max = 10_000_000.0;
                } else {
                    min = 1.0;
                    max = 9_999.0;
                }
            }
            case "TEXTAREA" -> maxLength = 500;
            case "TEXT" -> {
                minLength = required ? 1 : null;
                maxLength = isCodeLike(label, lower) ? 64 : 128;
            }
            case "EMAIL" -> maxLength = 128;
            case "PHONE" -> maxLength = 20;
            default -> {
                // DATE / SWITCH do not need length or numeric range
            }
        }

        return new FormFieldSpec(
                fieldKey,
                label,
                fieldType,
                required,
                placeholder,
                defaultValue,
                options,
                minLength,
                maxLength,
                min,
                max
        );
    }

    private String inferFieldType(String label, String lower, List<String> options, double[] numberBounds) {
        if (containsAny(label, "邮箱", "邮件") || containsAny(lower, "email", "mail")) {
            return "EMAIL";
        }
        if (containsAny(label, "手机", "电话", "联系方式", "座机") || containsAny(lower, "phone", "mobile", "tel")) {
            return "PHONE";
        }
        if (containsAny(label, "是否", "加急", "启用", "公开", "同意", "关键节点", "置顶")
                || containsAny(lower, "urgent", "enabled", "active", "public", "agree", "flag", "switch")) {
            return "SWITCH";
        }
        if (containsAny(label, "日期", "时间", "截止", "生日", "期限")
                || containsAny(lower, "date", "time", "deadline", "birthday")) {
            return "DATE";
        }
        if (containsAny(label, "备注", "说明", "原因", "事由", "描述", "详情", "意见", "内容", "反馈", "总结")
                || containsAny(lower, "remark", "reason", "description", "detail", "comment", "note", "summary")) {
            return "TEXTAREA";
        }
        if (numberBounds != null
                || containsAny(label, "数量", "件数", "人数", "天数", "时长", "评分", "分数", "年龄", "工龄",
                "金额", "预算", "价格", "单价", "费用", "总额", "成本", "税率", "折扣", "库存", "额度")
                || containsAny(lower, "count", "qty", "quantity", "amount", "price", "budget",
                "cost", "fee", "rating", "score", "days", "age", "number", "num", "stock")) {
            return "NUMBER";
        }
        if (!options.isEmpty()
                || containsAny(label, "状态", "优先级", "类别", "类型", "级别", "等级", "部门", "性别", "渠道", "方式", "分类")
                || containsAny(lower, "status", "priority", "category", "type", "level", "department",
                "dept", "gender", "channel", "method")) {
            return "SELECT";
        }
        return "TEXT";
    }

    private boolean resolveRequired(String fieldType, String lower, boolean explicitlyRequired, boolean explicitlyOptional) {
        if (explicitlyOptional) {
            return false;
        }
        if (explicitlyRequired) {
            return true;
        }
        if ("TEXTAREA".equals(fieldType) || "SWITCH".equals(fieldType)) {
            return false;
        }
        return !containsAny(lower, "remark", "note", "comment");
    }

    private List<String> extractOptionsFromHint(String hintText) {
        if (hintText == null || hintText.isBlank()) {
            return List.of();
        }
        if (NUMBER_RANGE_PATTERN.matcher(hintText).find()) {
            return List.of();
        }
        if (hintText.contains("/") || hintText.contains("|") || hintText.contains("、")
                || hintText.contains(",") || hintText.contains("，")) {
            String[] raw = hintText.split("[/|、,，]+");
            List<String> opts = new ArrayList<>();
            for (String item : raw) {
                String clean = item.trim();
                if (!clean.isEmpty() && !clean.equals("必填") && !clean.equals("选填")) {
                    opts.add(clean);
                }
            }
            if (opts.size() >= 2) {
                return List.copyOf(opts);
            }
        }
        return List.of();
    }

    private double[] extractNumberBounds(String hintText) {
        if (hintText == null || hintText.isBlank()) {
            return null;
        }
        Matcher matcher = NUMBER_RANGE_PATTERN.matcher(hintText);
        if (matcher.find()) {
            try {
                double low = Double.parseDouble(matcher.group(1));
                double high = Double.parseDouble(matcher.group(2));
                if (low <= high) {
                    return new double[]{low, high};
                }
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private List<String> defaultSelectOptions(String label, String lower) {
        if (containsAny(label, "部门") || containsAny(lower, "dept", "department")) {
            return List.of("研发工程中心", "财务合规中心", "产品运营中心", "综合行政部");
        }
        if (containsAny(label, "优先级", "级别", "等级") || containsAny(lower, "priority", "level")) {
            return List.of("高", "中", "低");
        }
        if (containsAny(label, "状态") || lower.contains("status")) {
            return List.of("待处理", "处理中", "已完成");
        }
        if (containsAny(label, "性别") || lower.contains("gender")) {
            return List.of("男", "女", "保密");
        }
        return List.of("标准类", "专项类", "其他");
    }

    private String buildPlaceholder(String label, String fieldType) {
        return switch (fieldType) {
            case "EMAIL" -> "请输入电子邮箱，例如 name@company.com";
            case "PHONE" -> "请输入 11 位手机号，例如 13800138000";
            case "DATE" -> "请选择" + label + "（YYYY-MM-DD）";
            case "SELECT" -> "请选择" + label;
            case "NUMBER" -> "请输入" + label;
            case "SWITCH" -> label;
            default -> "请输入" + label;
        };
    }

    private String deriveSlug(String formName, String fullRequirement) {
        List<String> tokens = new ArrayList<>();
        collectMappedTokens(formName, ZH_DOMAIN_GLOSSARY, tokens);
        if (tokens.isEmpty()) {
            collectMappedTokens(fullRequirement, ZH_DOMAIN_GLOSSARY, tokens);
        }
        if (tokens.isEmpty()) {
            Matcher ascii = ASCII_WORD_PATTERN.matcher(formName + " " + fullRequirement);
            while (ascii.find() && tokens.size() < 3) {
                String w = ascii.group().toLowerCase(Locale.ROOT);
                if (!Set.of("create", "design", "build", "generate", "form", "module", "table", "with", "fields")
                        .contains(w) && !tokens.contains(w)) {
                    tokens.add(w);
                }
            }
        }
        if (tokens.isEmpty()) {
            return "biz-record-" + shortChecksum(formName);
        }
        List<String> capped = tokens.size() > 3 ? tokens.subList(0, 3) : tokens;
        return String.join("-", capped);
    }

    private String deriveFieldKey(String label, String fieldType) {
        List<String> tokens = new ArrayList<>();
        collectMappedTokens(label, ZH_FIELD_GLOSSARY, tokens);
        if (tokens.isEmpty()) {
            collectMappedTokens(label, ZH_DOMAIN_GLOSSARY, tokens);
        }
        if (tokens.isEmpty()) {
            Matcher ascii = ASCII_WORD_PATTERN.matcher(label);
            while (ascii.find() && tokens.size() < 3) {
                String w = ascii.group().toLowerCase(Locale.ROOT);
                if (!tokens.contains(w)) {
                    tokens.add(w);
                }
            }
        }
        if (tokens.isEmpty()) {
            String prefix = switch (fieldType) {
                case "EMAIL" -> "contactEmail";
                case "PHONE" -> "contactPhone";
                case "DATE" -> "bizDate";
                case "NUMBER" -> "amountVal";
                case "SELECT" -> "category";
                case "SWITCH" -> "enabledFlag";
                case "TEXTAREA" -> "remark";
                default -> "field" + shortChecksum(label);
            };
            return sanitizeCamelKey(prefix);
        }
        List<String> capped = tokens.size() > 3 ? tokens.subList(0, 3) : tokens;
        StringBuilder camel = new StringBuilder(capped.get(0));
        for (int i = 1; i < capped.size(); i++) {
            String t = capped.get(i);
            camel.append(Character.toUpperCase(t.charAt(0))).append(t.substring(1));
        }
        return sanitizeCamelKey(camel.toString());
    }

    private void collectMappedTokens(String text, Map<String, String> glossary, List<String> target) {
        if (text == null || text.isBlank()) {
            return;
        }
        String remaining = text;
        for (Map.Entry<String, String> entry : glossary.entrySet()) {
            String key = entry.getKey();
            if (remaining.contains(key)) {
                for (String part : entry.getValue().split("-")) {
                    if (!part.isBlank() && !target.contains(part)) {
                        target.add(part);
                    }
                }
                remaining = remaining.replace(key, "");
                if (target.size() >= 2) {
                    return;
                }
            }
        }
    }

    private static final Set<String> RESERVED_ENTITY_FIELDS = Set.of(
            "id", "tenantId", "createdAt", "createdBy", "updatedAt", "updatedBy", "deleted", "version");

    private List<CodegenColumnSpec> mapFieldsToColumns(List<FormFieldSpec> fields) {
        List<CodegenColumnSpec> columns = new ArrayList<>();
        Set<String> usedCols = new HashSet<>();
        for (FormFieldSpec f : fields) {
            String fieldName = sanitizeCamelKey(f.fieldKey());
            if (RESERVED_ENTITY_FIELDS.contains(fieldName)) {
                fieldName = fieldName + "Val";
            }
            String columnName = camelToSnake(fieldName);
            while (!usedCols.add(columnName)) {
                columnName = columnName + "_ext";
                fieldName = fieldName + "Ext";
            }
            String lowerLabel = f.label() == null ? "" : f.label().toLowerCase(Locale.ROOT);
            String javaType;
            String mysqlType;
            String pgType;
            String formComponent;
            boolean searchable = false;
            boolean listVisible = true;

            switch (f.fieldType().toUpperCase(Locale.ROOT)) {
                case "NUMBER" -> {
                    if (isAmountLike(f.label(), lowerLabel)) {
                        javaType = "BigDecimal";
                        mysqlType = "DECIMAL(14,2)";
                        pgType = "NUMERIC(14,2)";
                    } else {
                        javaType = "Integer";
                        mysqlType = "INT";
                        pgType = "INTEGER";
                    }
                    formComponent = "NUMBER";
                }
                case "DATE" -> {
                    javaType = "LocalDate";
                    mysqlType = "DATE";
                    pgType = "DATE";
                    formComponent = "DATE";
                }
                case "SWITCH" -> {
                    javaType = "Boolean";
                    mysqlType = "TINYINT(1)";
                    pgType = "BOOLEAN";
                    formComponent = "SWITCH";
                }
                case "TEXTAREA" -> {
                    javaType = "String";
                    mysqlType = "VARCHAR(512)";
                    pgType = "VARCHAR(512)";
                    formComponent = "TEXTAREA";
                    listVisible = false;
                }
                case "SELECT" -> {
                    javaType = "String";
                    mysqlType = "VARCHAR(64)";
                    pgType = "VARCHAR(64)";
                    formComponent = "SELECT";
                    searchable = true;
                }
                case "PHONE" -> {
                    javaType = "String";
                    mysqlType = "VARCHAR(32)";
                    pgType = "VARCHAR(32)";
                    formComponent = "INPUT";
                    searchable = true;
                }
                case "EMAIL" -> {
                    javaType = "String";
                    mysqlType = "VARCHAR(128)";
                    pgType = "VARCHAR(128)";
                    formComponent = "INPUT";
                    searchable = true;
                }
                default -> {
                    javaType = "String";
                    mysqlType = isCodeLike(f.label(), lowerLabel) ? "VARCHAR(64)" : "VARCHAR(128)";
                    pgType = mysqlType;
                    formComponent = "INPUT";
                    searchable = true;
                }
            }

            columns.add(new CodegenColumnSpec(
                    columnName,
                    fieldName,
                    javaType,
                    mysqlType,
                    pgType,
                    f.label(),
                    f.required(),
                    searchable,
                    listVisible,
                    formComponent,
                    null,
                    f.options()
            ));
        }
        return List.copyOf(columns);
    }

    private void addFallbackFieldIfAbsent(List<FormFieldSpec> fields, Set<String> usedKeys, FormFieldSpec candidate) {
        if (usedKeys.add(candidate.fieldKey())) {
            fields.add(candidate);
        }
    }

    private String uniqueFieldKey(String base, Set<String> usedKeys) {
        String candidate = base;
        int suffix = 2;
        while (!usedKeys.add(candidate)) {
            candidate = base + suffix++;
        }
        return candidate;
    }

    private String sanitizeCamelKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return "bizField";
        }
        String cleaned = raw.replaceAll("[^A-Za-z0-9_]", "");
        if (cleaned.isEmpty() || !Character.isLetter(cleaned.charAt(0))) {
            cleaned = "f" + cleaned;
        }
        // Avoid boolean 'isXxx' ambiguity in Jackson / MyBatis-Plus beans
        if (cleaned.length() > 2 && cleaned.startsWith("is") && Character.isUpperCase(cleaned.charAt(2))) {
            cleaned = Character.toLowerCase(cleaned.charAt(2)) + cleaned.substring(3);
        }
        String result = Character.toLowerCase(cleaned.charAt(0)) + cleaned.substring(1);
        if (JAVA_RESERVED_WORDS.contains(result) || !SAFE_IDENTIFIER_PATTERN.matcher(result).matches()) {
            return result + "Val";
        }
        return result;
    }

    private String sanitizeKebab(String raw) {
        if (raw == null || raw.isBlank()) {
            return "custom-biz";
        }
        String cleaned = raw.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9-]+", "-")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-|-$", "");
        if (cleaned.isEmpty() || !Character.isLetter(cleaned.charAt(0))) {
            return "biz-" + (cleaned.isEmpty() ? "item" : cleaned);
        }
        return cleaned;
    }

    private String resolveModuleName(String explicitModuleName, String[] slugParts) {
        String raw = (explicitModuleName != null && !explicitModuleName.isBlank())
                ? explicitModuleName
                : (slugParts.length > 0 ? slugParts[0] : "biz");
        String cleaned = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (cleaned.isEmpty() || !Character.isLetter(cleaned.charAt(0)) || JAVA_RESERVED_WORDS.contains(cleaned)) {
            return "biz";
        }
        return cleaned;
    }

    private String resolvePackageName(String explicitPackageName, String moduleName) {
        if (explicitPackageName != null && !explicitPackageName.isBlank()) {
            String cleaned = explicitPackageName.trim().toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9.]", "")
                    .replaceAll("\\.{2,}", ".")
                    .replaceAll("^\\.|\\.$", "");
            if (cleaned.contains(".") && Character.isLetter(cleaned.charAt(0))) {
                return cleaned;
            }
        }
        return "com.bootfather.biz." + moduleName;
    }

    private String cleanBusinessTitle(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "业务单据";
        }
        return rawName.replaceAll("(?:表单|申请表|模块|系统)$", "").trim().isEmpty()
                ? rawName.trim()
                : rawName.replaceAll("(?:表单|模块|系统)$", "").trim();
    }

    private String toPascalCase(String kebab) {
        StringBuilder sb = new StringBuilder();
        for (String part : kebab.split("[-_]+")) {
            if (!part.isBlank()) {
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        String res = sb.toString();
        if (res.isEmpty() || !Character.isLetter(res.charAt(0))) {
            return "BizRecord";
        }
        return res;
    }

    private String camelToSnake(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    private boolean isAmountLike(String label, String lower) {
        return containsAny(label, "金额", "预算", "价格", "单价", "费用", "总额", "成本", "税率", "折扣", "额度")
                || containsAny(lower, "amount", "price", "budget", "cost", "fee");
    }

    private boolean isCodeLike(String label, String lower) {
        return containsAny(label, "编号", "编码", "单号", "工号", "代码", "序列号")
                || containsAny(lower, "code", "no", "serial", "sku");
    }

    private boolean containsAny(String source, String... needles) {
        if (source == null) {
            return false;
        }
        for (String needle : needles) {
            if (source.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String shortChecksum(String input) {
        CRC32 crc = new CRC32();
        crc.update(input.getBytes(StandardCharsets.UTF_8));
        return String.format("%08x", crc.getValue()).substring(0, 4);
    }

    private String serializeQuietly(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private String requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    private static Map<String, String> buildDomainGlossary() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("资产领用", "asset-requisition");
        map.put("项目里程碑", "project-milestone");
        map.put("费用报销", "expense-claim");
        map.put("差旅报销", "travel-expense");
        map.put("客户反馈", "customer-feedback");
        map.put("采购申请", "purchase-request");
        map.put("设备巡检", "device-inspection");
        map.put("员工入职", "employee-onboarding");
        map.put("合同审批", "contract-approval");
        map.put("工单", "service-ticket");
        map.put("资产", "asset");
        map.put("领用", "requisition");
        map.put("报销", "expense");
        map.put("请假", "leave");
        map.put("采购", "purchase");
        map.put("合同", "contract");
        map.put("客户", "customer");
        map.put("订单", "order");
        map.put("项目", "project");
        map.put("里程碑", "milestone");
        map.put("员工", "employee");
        map.put("设备", "device");
        map.put("库存", "inventory");
        map.put("会议", "meeting");
        map.put("反馈", "feedback");
        map.put("供应商", "supplier");
        map.put("预算", "budget");
        map.put("巡检", "inspection");
        map.put("车辆", "vehicle");
        map.put("发票", "invoice");
        map.put("预约", "booking");
        map.put("审批", "approval");
        map.put("商品", "product");
        map.put("课程", "course");
        map.put("图书", "book");
        // Collections.unmodifiableMap preserves LinkedHashMap insertion order; Map.copyOf randomizes iteration per JVM
        return Collections.unmodifiableMap(map);
    }

    private static Map<String, String> buildFieldGlossary() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("领用人", "applicant-name");
        map.put("申请人", "applicant-name");
        map.put("负责人", "owner-name");
        map.put("经办人", "handler-name");
        map.put("客户姓名", "customer-name");
        map.put("客户名称", "customer-name");
        map.put("资产名称", "asset-name");
        map.put("资产编号", "asset-code");
        map.put("资产类型", "asset-category");
        map.put("里程碑名称", "milestone-name");
        map.put("项目编号", "project-code");
        map.put("项目名称", "project-name");
        map.put("联系电话", "contact-phone");
        map.put("手机号", "contact-phone");
        map.put("联系邮箱", "contact-email");
        map.put("电子邮箱", "contact-email");
        map.put("预算金额", "budget-amount");
        map.put("报销金额", "expense-amount");
        map.put("合同金额", "contract-amount");
        map.put("领用数量", "quantity");
        map.put("领用部门", "department");
        map.put("所属部门", "department");
        map.put("领用日期", "requisition-date");
        map.put("计划日期", "target-date");
        map.put("目标日期", "target-date");
        map.put("开始日期", "start-date");
        map.put("结束日期", "end-date");
        map.put("截止日期", "due-date");
        map.put("关键节点", "key-milestone");
        map.put("是否加急", "urgent");
        map.put("加急", "urgent");
        map.put("是否启用", "enabled");
        map.put("备注说明", "remark");
        map.put("姓名", "full-name");
        map.put("名称", "name");
        map.put("标题", "title");
        map.put("编号", "code");
        map.put("编码", "code");
        map.put("单号", "order-no");
        map.put("数量", "quantity");
        map.put("人数", "headcount");
        map.put("天数", "days");
        map.put("评分", "rating");
        map.put("金额", "amount");
        map.put("预算", "budget");
        map.put("价格", "price");
        map.put("费用", "fee");
        map.put("部门", "department");
        map.put("邮箱", "email");
        map.put("手机", "phone");
        map.put("电话", "phone");
        map.put("日期", "biz-date");
        map.put("时间", "biz-time");
        map.put("优先级", "priority");
        map.put("状态", "status");
        map.put("类别", "category");
        map.put("类型", "category");
        map.put("分类", "category");
        map.put("备注", "remark");
        map.put("说明", "description");
        map.put("原因", "reason");
        map.put("事由", "reason");
        map.put("描述", "description");
        map.put("意见", "comment");
        return Collections.unmodifiableMap(map);
    }
}
