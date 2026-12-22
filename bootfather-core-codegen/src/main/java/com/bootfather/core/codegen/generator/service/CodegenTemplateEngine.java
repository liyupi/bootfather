package com.bootfather.core.codegen.generator.service;

import com.bootfather.core.codegen.generator.model.CodegenBlueprintDraft;
import com.bootfather.core.codegen.generator.model.CodegenColumnSpec;
import com.bootfather.core.codegen.generator.model.GeneratedCodeFile;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import freemarker.template.Configuration;
import freemarker.template.Template;
import freemarker.template.TemplateExceptionHandler;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.stereotype.Component;

/**
 * 基于 FreeMarker 2.3.35 的 BootFather 规范全栈源码渲染与 ZIP 打包引擎。
 *
 * <p>单次蓝图渲染稳定产出 9 个净室原创文件：Entity、Mapper、Service、Controller、ServiceTest、
 * MySQL 8 DDL + 权限种子、PostgreSQL 17 DDL + 权限种子、Vue 3.5 管理页与 TypeScript API 客户端；
 * 生成的全部 Java 源码默认满足 JDK 21 零报错编译、Checkstyle 与 ArchUnit 分层红线。</p>
 */
@Component
public class CodegenTemplateEngine {

    private static final Pattern SAFE_PACKAGE_PATTERN = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");
    private static final Pattern SAFE_ENTITY_PATTERN = Pattern.compile("^[A-Z][A-Za-z0-9]{1,63}$");
    private static final Pattern SAFE_MODULE_PATTERN = Pattern.compile("^[a-z][a-z0-9_-]{0,31}$");
    private static final Pattern SAFE_TABLE_PATTERN = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]{0,63}$");
    private static final Pattern SAFE_FIELD_PATTERN = Pattern.compile("^[a-z][A-Za-z0-9_]{0,63}$");
    private static final Pattern SAFE_SQL_TYPE_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_ (),]{0,60}$");
    private static final Pattern SAFE_PERM_PREFIX_PATTERN = Pattern.compile("^[a-z][a-z0-9:_-]{1,63}$");
    private static final Pattern SAFE_DICT_TYPE_PATTERN = Pattern.compile("^[a-zA-Z0-9_:-]{1,64}$");

    private static final Set<String> SUPPORTED_JAVA_TYPES = Set.of(
            "String", "Integer", "Long", "Double", "BigDecimal", "Boolean", "LocalDate", "LocalDateTime"
    );
    private static final Set<String> SUPPORTED_TEMPLATE_TYPES = Set.of("CRUD", "TREE", "MASTER_DETAIL");
    private static final Set<String> RESERVED_BASE_FIELDS = Set.of(
            "id", "tenantId", "createdAt", "createdBy", "updatedAt", "updatedBy", "deleted", "version"
    );
    private static final Set<String> RESERVED_BASE_COLUMNS = Set.of(
            "id", "tenant_id", "created_at", "created_by", "updated_at", "updated_by", "deleted", "version"
    );
    private static final Set<String> JAVA_KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
            "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
            "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
            "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
            "volatile", "while", "record", "sealed", "permits", "var", "yield", "true", "false", "null"
    );

    private final Configuration freemarkerConfig;

    public CodegenTemplateEngine() {
        Configuration cfg = new Configuration(Configuration.VERSION_2_3_35);
        cfg.setClassLoaderForTemplateLoading(CodegenTemplateEngine.class.getClassLoader(), "templates/codegen");
        cfg.setDefaultEncoding(StandardCharsets.UTF_8.name());
        cfg.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        cfg.setNumberFormat("0.######");
        cfg.setLogTemplateExceptions(false);
        cfg.setWrapUncheckedExceptions(true);
        this.freemarkerConfig = cfg;
    }

    /**
     * 校验蓝图契约并渲染全部 9 个全栈源码文件。
     *
     * @param blueprint 代码生成蓝图
     * @return 9 个标准化源码制品列表
     */
    public List<GeneratedCodeFile> renderAll(CodegenBlueprintDraft blueprint) {
        validateBlueprint(blueprint);
        Map<String, Object> model = buildTemplateModel(blueprint);

        String packagePath = String.valueOf(model.get("packagePath"));
        String entityName = blueprint.entityName().trim();
        String moduleName = blueprint.moduleName().trim();
        String kebabName = String.valueOf(model.get("kebabName"));
        String tableName = blueprint.tableName().trim();

        List<GeneratedCodeFile> files = new ArrayList<>(9);
        files.add(renderFile("Entity.java.ftl",
                "src/main/java/" + packagePath + "/domain/" + entityName + "Entity.java",
                entityName + "Entity.java", "java", model));
        files.add(renderFile("Mapper.java.ftl",
                "src/main/java/" + packagePath + "/mapper/" + entityName + "Mapper.java",
                entityName + "Mapper.java", "java", model));
        files.add(renderFile("Service.java.ftl",
                "src/main/java/" + packagePath + "/service/" + entityName + "Service.java",
                entityName + "Service.java", "java", model));
        files.add(renderFile("Controller.java.ftl",
                "src/main/java/" + packagePath + "/web/" + entityName + "Controller.java",
                entityName + "Controller.java", "java", model));
        files.add(renderFile("ServiceTest.java.ftl",
                "src/test/java/" + packagePath + "/" + entityName + "ServiceTest.java",
                entityName + "ServiceTest.java", "java", model));
        files.add(renderFile("MigrationMysql.sql.ftl",
                "sql/mysql/" + tableName + ".sql",
                tableName + ".sql", "sql", model));
        files.add(renderFile("MigrationPostgres.sql.ftl",
                "sql/postgresql/" + tableName + ".sql",
                tableName + ".sql", "sql", model));
        files.add(renderFile("AdminView.vue.ftl",
                "ui-admin/src/views/" + moduleName + "/" + entityName + "View.vue",
                entityName + "View.vue", "vue", model));
        files.add(renderFile("ApiClient.ts.ftl",
                "ui-admin/src/api/" + kebabName + ".ts",
                kebabName + ".ts", "typescript", model));
        return List.copyOf(files);
    }

    /**
     * 将渲染后的全部源码文件打包为标准 UTF-8 {@code .zip} 字节流。
     *
     * @param files 渲染出的源码文件列表
     * @return ZIP 压缩包字节数组
     */
    public byte[] packageAsZip(List<GeneratedCodeFile> files) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            for (GeneratedCodeFile file : files) {
                ZipEntry entry = new ZipEntry(file.path());
                zos.putNextEntry(entry);
                zos.write(file.content().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            zos.finish();
            return baos.toByteArray();
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "打包代码生成 ZIP 压缩包失败: " + ex.getMessage(), ex);
        }
    }

    /**
     * 校验蓝图元数据与字段规格，阻止非法 Java 标识符或 SQL 标识进入模板渲染。
     *
     * @param blueprint 待校验蓝图
     */
    public void validateBlueprint(CodegenBlueprintDraft blueprint) {
        if (blueprint == null) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "代码生成蓝图不能为空");
        }
        List<String> errors = new ArrayList<>();
        if (blueprint.packageName() == null || !SAFE_PACKAGE_PATTERN.matcher(blueprint.packageName().trim()).matches()) {
            errors.add("packageName 必须是合法的 Java 小写包名，例如 com.bootfather.biz.asset");
        }
        if (blueprint.entityName() == null || !SAFE_ENTITY_PATTERN.matcher(blueprint.entityName().trim()).matches()) {
            errors.add("entityName 必须是合法的大驼峰 Java 类名，例如 AssetRequisition");
        }
        if (blueprint.moduleName() == null || !SAFE_MODULE_PATTERN.matcher(blueprint.moduleName().trim()).matches()) {
            errors.add("moduleName 必须是小写模块名，例如 asset");
        }
        if (blueprint.tableName() == null || !SAFE_TABLE_PATTERN.matcher(blueprint.tableName().trim()).matches()) {
            errors.add("tableName 必须是合法的数据库物理表名，例如 bf_biz_asset_requisition");
        }
        if (blueprint.templateType() != null && !blueprint.templateType().isBlank()
                && !SUPPORTED_TEMPLATE_TYPES.contains(blueprint.templateType().trim().toUpperCase(Locale.ROOT))) {
            errors.add("不支持的 templateType: " + blueprint.templateType() + "（仅支持 CRUD / TREE / MASTER_DETAIL）");
        }
        if (blueprint.permissionPrefix() != null && !blueprint.permissionPrefix().isBlank()
                && !SAFE_PERM_PREFIX_PATTERN.matcher(blueprint.permissionPrefix().trim()).matches()) {
            errors.add("permissionPrefix 仅允许小写字母、数字及 : _ - 组成（2~64 字符）: " + blueprint.permissionPrefix());
        }
        if (blueprint.columns() == null || blueprint.columns().isEmpty()) {
            errors.add("蓝图至少需要定义 1 个业务字段列");
        } else {
            Set<String> seenFields = new java.util.HashSet<>();
            Set<String> seenColumns = new java.util.HashSet<>();
            for (CodegenColumnSpec col : blueprint.columns()) {
                if (col == null) {
                    errors.add("存在空字段定义");
                    continue;
                }
                String fName = col.fieldName() == null ? "" : col.fieldName().trim();
                String cName = col.columnName() == null ? "" : col.columnName().trim();
                if (fName.isEmpty() || !SAFE_FIELD_PATTERN.matcher(fName).matches()) {
                    errors.add("字段 fieldName 不合法: " + col.fieldName());
                } else if (JAVA_KEYWORDS.contains(fName)) {
                    errors.add("字段 fieldName 不能使用 Java 保留关键字: " + fName);
                } else if (RESERVED_BASE_FIELDS.contains(fName)) {
                    errors.add("字段 fieldName 与 AuditableEntity 基类审计字段冲突: " + fName);
                } else if (!seenFields.add(fName)) {
                    errors.add("存在重复的字段 fieldName: " + fName);
                }
                if (cName.isEmpty() || !SAFE_TABLE_PATTERN.matcher(cName).matches()) {
                    errors.add("字段 columnName 不合法: " + col.columnName());
                } else if (RESERVED_BASE_COLUMNS.contains(cName.toLowerCase(Locale.ROOT))) {
                    errors.add("字段 columnName 与基类保留审计列冲突: " + cName);
                } else if (!seenColumns.add(cName.toLowerCase(Locale.ROOT))) {
                    errors.add("存在重复的物理列 columnName: " + cName);
                }
                if (col.javaType() == null || !SUPPORTED_JAVA_TYPES.contains(col.javaType().trim())) {
                    errors.add("字段 [" + col.fieldName() + "] 不支持的 javaType: " + col.javaType());
                }
                if (col.sqlTypeMysql() != null && !col.sqlTypeMysql().isBlank()
                        && !isSafeSqlType(col.sqlTypeMysql())) {
                    errors.add("字段 [" + col.fieldName() + "] 存在非法 MySQL 字段类型（禁止注入语句）: "
                            + col.sqlTypeMysql());
                }
                if (col.sqlTypePg() != null && !col.sqlTypePg().isBlank()
                        && !isSafeSqlType(col.sqlTypePg())) {
                    errors.add("字段 [" + col.fieldName() + "] 存在非法 PostgreSQL 字段类型（禁止注入语句）: "
                            + col.sqlTypePg());
                }
                if (col.dictType() != null && !col.dictType().isBlank()
                        && !SAFE_DICT_TYPE_PATTERN.matcher(col.dictType().trim()).matches()) {
                    errors.add("字段 [" + col.fieldName() + "] 的 dictType 仅允许字母、数字及 _ : -（1~64 字符）: "
                            + col.dictType());
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "代码生成蓝图校验未通过: " + String.join("; ", errors));
        }
    }

    private GeneratedCodeFile renderFile(String templateName,
                                         String path,
                                         String fileName,
                                         String language,
                                         Map<String, Object> model) {
        try {
            Template template = freemarkerConfig.getTemplate(templateName);
            StringWriter writer = new StringWriter();
            template.process(model, writer);
            return new GeneratedCodeFile(path, fileName, language, writer.toString());
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR,
                    "渲染代码模板 [" + templateName + "] 失败: " + ex.getMessage(), ex);
        }
    }

    private Map<String, Object> buildTemplateModel(CodegenBlueprintDraft blueprint) {
        String entityName = blueprint.entityName().trim();
        String packageName = blueprint.packageName().trim();
        String moduleName = blueprint.moduleName().trim().toLowerCase(Locale.ROOT);
        String tableName = blueprint.tableName().trim();
        String businessTitle = (blueprint.businessTitle() == null || blueprint.businessTitle().isBlank())
                ? entityName : blueprint.businessTitle().trim();
        String permissionPrefix = (blueprint.permissionPrefix() == null || blueprint.permissionPrefix().isBlank())
                ? moduleName + ":" + camelToKebab(entityName).replace('-', '_')
                : blueprint.permissionPrefix().trim();
        String author = (blueprint.author() == null || blueprint.author().isBlank())
                ? "BootFather Codegen" : blueprint.author().trim();
        String templateType = (blueprint.templateType() == null || blueprint.templateType().isBlank())
                ? "CRUD" : blueprint.templateType().trim().toUpperCase(Locale.ROOT);
        long parentMenuId = (blueprint.parentMenuId() == null || blueprint.parentMenuId() < 0L)
                ? 0L : blueprint.parentMenuId();

        List<Map<String, Object>> columnModels = new ArrayList<>();
        List<Map<String, Object>> searchableStringColumns = new ArrayList<>();
        List<Map<String, Object>> listColumns = new ArrayList<>();
        boolean hasStringColumn = false;
        boolean hasBigDecimal = false;
        boolean hasLocalDate = false;
        boolean hasLocalDateTime = false;
        boolean hasRequiredString = false;
        boolean hasRequiredNonString = false;
        boolean hasDictColumn = false;
        boolean hasParentIdColumn = false;
        boolean parentIdIsLong = true;

        for (CodegenColumnSpec col : blueprint.columns()) {
            String javaType = col.javaType().trim();
            String fieldName = col.fieldName().trim();
            String pascalField = Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
            String label = (col.label() == null || col.label().isBlank()) ? fieldName : col.label().trim();
            String formComponent = (col.formComponent() == null || col.formComponent().isBlank())
                    ? "INPUT" : col.formComponent().trim().toUpperCase(Locale.ROOT);
            String dictType = (col.dictType() == null || col.dictType().isBlank()) ? "" : col.dictType().trim();
            List<String> options = col.options() == null ? List.of() : col.options().stream()
                    .filter(opt -> opt != null && !opt.isBlank())
                    .map(this::escapeSingleLine)
                    .toList();
            if (!dictType.isEmpty()) {
                hasDictColumn = true;
            }
            if ("parentId".equals(fieldName) && ("Long".equals(javaType) || "Integer".equals(javaType))) {
                hasParentIdColumn = true;
                parentIdIsLong = "Long".equals(javaType);
            }

            if ("String".equals(javaType)) {
                hasStringColumn = true;
            } else if ("BigDecimal".equals(javaType)) {
                hasBigDecimal = true;
            } else if ("LocalDate".equals(javaType)) {
                hasLocalDate = true;
            } else if ("LocalDateTime".equals(javaType)) {
                hasLocalDateTime = true;
            }
            if (col.required()) {
                if ("String".equals(javaType)) {
                    hasRequiredString = true;
                } else {
                    hasRequiredNonString = true;
                }
            }

            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("columnName", col.columnName().trim());
            cm.put("fieldName", fieldName);
            cm.put("pascalFieldName", pascalField);
            cm.put("javaType", javaType);
            cm.put("tsType", toTsType(javaType));
            cm.put("sqlTypeMysql", resolveSqlType(col.sqlTypeMysql(), javaType, false));
            cm.put("sqlTypePg", resolveSqlType(col.sqlTypePg(), javaType, true));
            cm.put("label", escapeSingleLine(label));
            cm.put("required", col.required());
            cm.put("searchable", col.searchable());
            cm.put("listVisible", col.listVisible());
            cm.put("formComponent", formComponent);
            cm.put("dictType", escapeSingleLine(dictType));
            cm.put("options", options);
            cm.put("sampleJavaLiteral", sampleJavaLiteral(javaType, fieldName, false));
            cm.put("updatedSampleJavaLiteral", sampleJavaLiteral(javaType, fieldName, true));
            cm.put("tsDefaultValue", toTsDefaultValue(javaType));

            columnModels.add(cm);
            if (col.searchable() && "String".equals(javaType)) {
                searchableStringColumns.add(cm);
            }
            if (col.listVisible()) {
                listColumns.add(cm);
            }
        }
        if (listColumns.isEmpty() && !columnModels.isEmpty()) {
            listColumns.add(columnModels.get(0));
        }
        boolean hasListDictColumn = listColumns.stream()
                .anyMatch(c -> !String.valueOf(c.getOrDefault("dictType", "")).isEmpty());

        int seedReadPermId = computeDeterministicPermId(tableName);

        Map<String, Object> model = new LinkedHashMap<>();
        model.put("blueprintCode", blueprint.blueprintCode());
        model.put("moduleName", moduleName);
        model.put("packageName", packageName);
        model.put("packagePath", packageName.replace('.', '/'));
        model.put("entityName", entityName);
        model.put("entityVar", Character.toLowerCase(entityName.charAt(0)) + entityName.substring(1));
        model.put("kebabName", camelToKebab(entityName));
        model.put("tableName", tableName);
        model.put("tenantIndexName", computeTenantIndexName(tableName));
        model.put("businessTitle", escapeSingleLine(businessTitle));
        model.put("excelSheetName", sanitizeExcelSheetName(businessTitle));
        model.put("permissionPrefix", permissionPrefix);
        model.put("author", escapeSingleLine(author));
        model.put("templateType", templateType);
        model.put("isTreeTemplate", "TREE".equals(templateType));
        model.put("isMasterDetailTemplate", "MASTER_DETAIL".equals(templateType));
        model.put("parentMenuId", parentMenuId);
        model.put("hasDictColumn", hasDictColumn);
        model.put("hasListDictColumn", hasListDictColumn);
        model.put("hasParentIdColumn", hasParentIdColumn);
        model.put("parentIdIsLong", parentIdIsLong);
        model.put("columns", columnModels);
        model.put("searchableStringColumns", searchableStringColumns);
        model.put("listColumns", listColumns);
        model.put("hasStringColumn", hasStringColumn);
        model.put("hasBigDecimal", hasBigDecimal);
        model.put("hasLocalDate", hasLocalDate);
        model.put("hasLocalDateTime", hasLocalDateTime);
        model.put("hasRequiredString", hasRequiredString);
        model.put("hasRequiredNonString", hasRequiredNonString);
        model.put("seedReadPermId", seedReadPermId);
        model.put("seedWritePermId", seedReadPermId + 1);
        return model;
    }

    private String toTsType(String javaType) {
        return switch (javaType) {
            case "Long" -> "number | string";
            case "Integer", "Double", "BigDecimal" -> "number";
            case "Boolean" -> "boolean";
            default -> "string";
        };
    }

    private String toTsDefaultValue(String javaType) {
        return switch (javaType) {
            case "Long" -> "'0'";
            case "Integer", "Double", "BigDecimal" -> "0";
            case "Boolean" -> "false";
            default -> "''";
        };
    }

    private String sampleJavaLiteral(String javaType, String fieldName, boolean updated) {
        return switch (javaType) {
            case "Integer" -> updated ? "20" : "10";
            case "Long" -> updated ? "200L" : "100L";
            case "Double" -> updated ? "99.5" : "42.5";
            case "BigDecimal" -> updated ? "new BigDecimal(\"2560.00\")" : "new BigDecimal(\"1280.00\")";
            case "Boolean" -> updated ? "Boolean.FALSE" : "Boolean.TRUE";
            case "LocalDate" -> updated ? "LocalDate.of(2026, 12, 20)" : "LocalDate.of(2026, 12, 1)";
            case "LocalDateTime" -> updated
                    ? "LocalDateTime.of(2026, 12, 20, 14, 30)"
                    : "LocalDateTime.of(2026, 12, 1, 9, 0)";
            default -> "\"" + (updated ? "updated-" : "sample-") + fieldName + "\"";
        };
    }

    private boolean isSafeSqlType(String rawSqlType) {
        String trimmed = rawSqlType.trim();
        if (trimmed.contains(";") || trimmed.contains("--") || trimmed.contains("/*") || trimmed.contains("*/")) {
            return false;
        }
        return SAFE_SQL_TYPE_PATTERN.matcher(trimmed).matches();
    }

    private String resolveSqlType(String explicit, String javaType, boolean postgres) {
        if (explicit != null && !explicit.isBlank()) {
            if (!isSafeSqlType(explicit)) {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                        "非法的 SQL 字段类型定义: " + explicit);
            }
            return explicit.trim();
        }
        return switch (javaType) {
            case "Long" -> "BIGINT";
            case "Integer" -> postgres ? "INTEGER" : "INT";
            case "Double" -> postgres ? "DOUBLE PRECISION" : "DOUBLE";
            case "BigDecimal" -> postgres ? "NUMERIC(14,2)" : "DECIMAL(14,2)";
            case "Boolean" -> postgres ? "BOOLEAN" : "TINYINT(1)";
            case "LocalDate" -> "DATE";
            case "LocalDateTime" -> postgres ? "TIMESTAMP" : "DATETIME";
            default -> "VARCHAR(128)";
        };
    }

    private String camelToKebab(String input) {
        return input.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
    }

    private String escapeSingleLine(String text) {
        return text.replace("\\", "")
                .replace("*/", "* /")
                .replace("{{", "")
                .replace("}}", "")
                .replace("<", "")
                .replace(">", "")
                .replace("\"", "")
                .replace("'", "")
                .replace("\r", " ")
                .replace("\n", " ")
                .trim();
    }

    private String computeTenantIndexName(String tableName) {
        String candidate = "idx_" + tableName + "_tenant";
        if (candidate.length() <= 63) {
            return candidate;
        }
        CRC32 crc = new CRC32();
        crc.update(tableName.getBytes(StandardCharsets.UTF_8));
        String hash = String.format("%08x", crc.getValue());
        // 4 ("idx_") + 43 + 1 ("_") + 8 (hash) + 7 ("_tenant") = 63 chars (PG & MySQL safe identifier limit)
        return "idx_" + tableName.substring(0, 43) + "_" + hash + "_tenant";
    }

    private String sanitizeExcelSheetName(String rawTitle) {
        String cleaned = (rawTitle == null ? "" : rawTitle)
                .replaceAll("[\\\\/?*\\[\\]:\"'\\r\\n]", "_")
                .trim();
        if (cleaned.isEmpty()) {
            return "Export";
        }
        return cleaned.length() > 31 ? cleaned.substring(0, 31) : cleaned;
    }

    private int computeDeterministicPermId(String tableName) {
        CRC32 crc = new CRC32();
        crc.update(tableName.getBytes(StandardCharsets.UTF_8));
        return 91000 + (int) (crc.getValue() % 4000) * 2;
    }
}
