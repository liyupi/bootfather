package com.bootfather.core.codegen.generator.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.codegen.form.service.NaturalLanguageSchemaParser;
import com.bootfather.core.codegen.generator.domain.CodegenBlueprintEntity;
import com.bootfather.core.codegen.generator.mapper.CodegenBlueprintMapper;
import com.bootfather.core.codegen.generator.model.CodegenBlueprintDraft;
import com.bootfather.core.codegen.generator.model.CodegenColumnSpec;
import com.bootfather.core.codegen.generator.model.DatabaseTableSummary;
import com.bootfather.core.codegen.generator.model.GeneratedCodeFile;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 双原生数据库自省 + AI 起草 + FreeMarker 全栈规范代码生成核心领域服务。
 */
@Service
public class CodegenService {

    private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "DRAFT", "DISABLED");

    private final CodegenBlueprintMapper blueprintMapper;
    private final DatabaseTableInspector tableInspector;
    private final CodegenTemplateEngine templateEngine;
    private final NaturalLanguageSchemaParser nlParser;
    private final ObjectMapper objectMapper;

    public CodegenService(CodegenBlueprintMapper blueprintMapper,
                          DatabaseTableInspector tableInspector,
                          CodegenTemplateEngine templateEngine,
                          NaturalLanguageSchemaParser nlParser,
                          ObjectMapper objectMapper) {
        this.blueprintMapper = blueprintMapper;
        this.tableInspector = tableInspector;
        this.templateEngine = templateEngine;
        this.nlParser = nlParser;
        this.objectMapper = objectMapper;
    }

    public List<DatabaseTableSummary> listDatabaseTables() {
        return tableInspector.listTables();
    }

    public List<CodegenColumnSpec> inspectTableColumns(String tableName) {
        return tableInspector.inspectTableColumns(tableName);
    }

    public List<BlueprintView> listBlueprints(String keyword) {
        LambdaQueryWrapper<CodegenBlueprintEntity> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(CodegenBlueprintEntity::getBlueprintCode, kw)
                    .or().like(CodegenBlueprintEntity::getEntityName, kw)
                    .or().like(CodegenBlueprintEntity::getTableName, kw)
                    .or().like(CodegenBlueprintEntity::getBusinessTitle, kw));
        }
        wrapper.orderByDesc(CodegenBlueprintEntity::getUpdatedAt, CodegenBlueprintEntity::getId);
        return blueprintMapper.selectList(wrapper).stream()
                .map(this::toView)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public BlueprintView createBlueprint(SaveBlueprintCommand command) {
        String code = requireTrimmed(command.blueprintCode(), "blueprintCode 不能为空");
        Long dup = blueprintMapper.selectCount(new LambdaQueryWrapper<CodegenBlueprintEntity>()
                .eq(CodegenBlueprintEntity::getBlueprintCode, code));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "代码蓝图编码已存在: " + code);
        }

        List<CodegenColumnSpec> columns = normalizeColumns(resolveColumns(command.columns(), command.columnsJson()));
        BlueprintMeta jsonMeta = extractMeta(command.columnsJson());
        String templateType = (command.templateType() != null && !command.templateType().isBlank())
                ? normalizeTemplateType(command.templateType()) : jsonMeta.templateType();
        long parentMenuId = command.parentMenuId() != null
                ? normalizeParentMenuId(command.parentMenuId()) : jsonMeta.parentMenuId();
        String encodedColumnsJson = serializeColumnsWithMeta(columns, templateType, parentMenuId);
        CodegenBlueprintDraft draft = new CodegenBlueprintDraft(
                code,
                requireTrimmed(command.moduleName(), "moduleName 不能为空"),
                requireTrimmed(command.packageName(), "packageName 不能为空"),
                requireTrimmed(command.entityName(), "entityName 不能为空"),
                requireTrimmed(command.tableName(), "tableName 不能为空"),
                requireTrimmed(command.businessTitle(), "businessTitle 不能为空"),
                requireTrimmed(command.permissionPrefix(), "permissionPrefix 不能为空"),
                normalizeAuthor(command.author()),
                columns,
                encodedColumnsJson,
                normalizeStatus(command.status()),
                templateType,
                parentMenuId
        );
        templateEngine.validateBlueprint(draft);

        CodegenBlueprintEntity entity = new CodegenBlueprintEntity();
        entity.setBlueprintCode(draft.blueprintCode());
        entity.setModuleName(draft.moduleName());
        entity.setPackageName(draft.packageName());
        entity.setEntityName(draft.entityName());
        entity.setTableName(draft.tableName());
        entity.setBusinessTitle(draft.businessTitle());
        entity.setPermissionPrefix(draft.permissionPrefix());
        entity.setAuthor(draft.author());
        entity.setColumnsJson(draft.columnsJson());
        entity.setStatus(draft.status());
        blueprintMapper.insert(entity);
        return toView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public BlueprintView updateBlueprint(Long id, SaveBlueprintCommand command) {
        CodegenBlueprintEntity entity = requireBlueprint(id);
        BlueprintMeta existingMeta = extractMeta(entity.getColumnsJson());
        String moduleName = nonBlankOr(command.moduleName(), entity.getModuleName());
        String packageName = nonBlankOr(command.packageName(), entity.getPackageName());
        String entityName = nonBlankOr(command.entityName(), entity.getEntityName());
        String tableName = nonBlankOr(command.tableName(), entity.getTableName());
        String businessTitle = nonBlankOr(command.businessTitle(), entity.getBusinessTitle());
        String permissionPrefix = nonBlankOr(command.permissionPrefix(), entity.getPermissionPrefix());
        String author = command.author() != null ? normalizeAuthor(command.author()) : entity.getAuthor();
        String status = command.status() != null && !command.status().isBlank()
                ? normalizeStatus(command.status()) : entity.getStatus();
        BlueprintMeta incomingMeta = extractMeta(command.columnsJson());
        String templateType = (command.templateType() != null && !command.templateType().isBlank())
                ? normalizeTemplateType(command.templateType())
                : (hasMetaEnvelope(command.columnsJson()) ? incomingMeta.templateType() : existingMeta.templateType());
        long parentMenuId = command.parentMenuId() != null
                ? normalizeParentMenuId(command.parentMenuId())
                : (hasMetaEnvelope(command.columnsJson()) ? incomingMeta.parentMenuId() : existingMeta.parentMenuId());

        List<CodegenColumnSpec> columns = (command.columns() != null && !command.columns().isEmpty())
                || (command.columnsJson() != null && !command.columnsJson().isBlank())
                ? normalizeColumns(resolveColumns(command.columns(), command.columnsJson()))
                : normalizeColumns(parseColumnsSafe(entity.getColumnsJson()));

        String encodedColumnsJson = serializeColumnsWithMeta(columns, templateType, parentMenuId);
        CodegenBlueprintDraft draft = new CodegenBlueprintDraft(
                entity.getBlueprintCode(),
                moduleName,
                packageName,
                entityName,
                tableName,
                businessTitle,
                permissionPrefix,
                author,
                columns,
                encodedColumnsJson,
                status,
                templateType,
                parentMenuId
        );
        templateEngine.validateBlueprint(draft);

        entity.setModuleName(draft.moduleName());
        entity.setPackageName(draft.packageName());
        entity.setEntityName(draft.entityName());
        entity.setTableName(draft.tableName());
        entity.setBusinessTitle(draft.businessTitle());
        entity.setPermissionPrefix(draft.permissionPrefix());
        entity.setAuthor(draft.author());
        entity.setColumnsJson(draft.columnsJson());
        entity.setStatus(draft.status());
        blueprintMapper.updateById(entity);
        return toView(entity);
    }

    /**
     * 重新自省蓝图关联的数据库物理表，将新增字段安全合并至蓝图定义中（保留已有字段的手工标签、字典与表单组件定制）。
     *
     * @param id 蓝图主键
     * @return 同步合并后的蓝图视图
     */
    @Transactional(rollbackFor = Exception.class)
    public BlueprintView syncFromDatabase(Long id) {
        CodegenBlueprintEntity entity = requireBlueprint(id);
        BlueprintMeta existingMeta = extractMeta(entity.getColumnsJson());
        List<CodegenColumnSpec> existingCols = parseColumnsSafe(entity.getColumnsJson());
        List<CodegenColumnSpec> dbCols = tableInspector.inspectTableColumns(entity.getTableName());
        if (dbCols == null || dbCols.isEmpty()) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND,
                    "数据库中未找到目标物理表的业务列: " + entity.getTableName());
        }

        Map<String, CodegenColumnSpec> existingByCol = new LinkedHashMap<>();
        for (CodegenColumnSpec col : existingCols) {
            if (col.columnName() != null) {
                existingByCol.put(col.columnName().trim().toLowerCase(Locale.ROOT), col);
            }
        }

        List<CodegenColumnSpec> merged = new ArrayList<>();
        for (CodegenColumnSpec dbCol : dbCols) {
            String key = dbCol.columnName().trim().toLowerCase(Locale.ROOT);
            CodegenColumnSpec prev = existingByCol.remove(key);
            if (prev != null) {
                merged.add(new CodegenColumnSpec(
                        dbCol.columnName(),
                        prev.fieldName(),
                        dbCol.javaType(),
                        dbCol.sqlTypeMysql(),
                        dbCol.sqlTypePg(),
                        (prev.label() != null && !prev.label().isBlank()) ? prev.label() : dbCol.label(),
                        prev.required(),
                        prev.searchable(),
                        prev.listVisible(),
                        prev.formComponent(),
                        prev.dictType(),
                        prev.options()
                ));
            } else {
                merged.add(dbCol);
            }
        }
        // 保留尚未落库的自定义设计字段，避免同步丢失用户草稿列
        merged.addAll(existingByCol.values());

        entity.setColumnsJson(serializeColumnsWithMeta(merged, existingMeta.templateType(), existingMeta.parentMenuId()));
        blueprintMapper.updateById(entity);
        return toView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteBlueprint(Long id) {
        CodegenBlueprintEntity entity = requireBlueprint(id);
        blueprintMapper.deleteById(entity.getId());
    }

    /**
     * 基于自然语言需求自动起草全栈代码生成蓝图（未入库，前端可预览与微调后保存）。
     *
     * @param subject 当前登录主体
     * @param command 自然语言起草指令
     * @return 代码蓝图草稿
     */
    public CodegenBlueprintDraft aiDraftBlueprint(AuthSubject subject, AiDraftBlueprintCommand command) {
        if (command == null || command.requirement() == null || command.requirement().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "自然语言模块需求 requirement 不能为空");
        }
        return nlParser.parseToCodegenBlueprint(
                command.requirement(),
                command.moduleName(),
                command.packageName(),
                command.providerCode(),
                subject
        );
    }

    /**
     * 直接对任意蓝图草稿执行 FreeMarker 全栈源码渲染（9 个文件），供预览、下载及编译验证复用。
     *
     * @param draft 蓝图草稿
     * @return 9 个生成的源码文件
     */
    public List<GeneratedCodeFile> renderFiles(CodegenBlueprintDraft draft) {
        return templateEngine.renderAll(draft);
    }

    /**
     * 预览已持久化蓝图生成的全部 9 个全栈源码文件。
     *
     * @param blueprintId 蓝图主键
     * @return 源码文件列表
     */
    public List<GeneratedCodeFile> previewBlueprint(Long blueprintId) {
        CodegenBlueprintEntity entity = requireBlueprint(blueprintId);
        return renderFiles(toDraft(entity));
    }

    /**
     * 渲染并打包指定蓝图为可直接解压合入工程的 {@code .zip} 压缩包。
     *
     * @param blueprintId 蓝图主键
     * @return ZIP 字节流及建议下载文件名
     */
    public ZipDownloadBundle downloadBlueprintZip(Long blueprintId) {
        CodegenBlueprintEntity entity = requireBlueprint(blueprintId);
        List<GeneratedCodeFile> files = renderFiles(toDraft(entity));
        byte[] zipBytes = templateEngine.packageAsZip(files);
        String filename = entity.getEntityName() + "-codegen.zip";
        return new ZipDownloadBundle(filename, zipBytes);
    }

    private CodegenBlueprintEntity requireBlueprint(Long id) {
        CodegenBlueprintEntity entity = blueprintMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "代码生成蓝图不存在: " + id);
        }
        return entity;
    }

    private CodegenBlueprintDraft toDraft(CodegenBlueprintEntity entity) {
        List<CodegenColumnSpec> cols = parseColumnsStrictly(entity.getColumnsJson());
        BlueprintMeta meta = extractMeta(entity.getColumnsJson());
        return new CodegenBlueprintDraft(
                entity.getBlueprintCode(),
                entity.getModuleName(),
                entity.getPackageName(),
                entity.getEntityName(),
                entity.getTableName(),
                entity.getBusinessTitle(),
                entity.getPermissionPrefix(),
                entity.getAuthor(),
                cols,
                entity.getColumnsJson(),
                entity.getStatus(),
                meta.templateType(),
                meta.parentMenuId()
        );
    }

    private BlueprintView toView(CodegenBlueprintEntity entity) {
        BlueprintMeta meta = extractMeta(entity.getColumnsJson());
        return new BlueprintView(
                entity.getId(),
                entity.getBlueprintCode(),
                entity.getModuleName(),
                entity.getPackageName(),
                entity.getEntityName(),
                entity.getTableName(),
                entity.getBusinessTitle(),
                entity.getPermissionPrefix(),
                entity.getAuthor(),
                entity.getColumnsJson(),
                parseColumnsSafe(entity.getColumnsJson()),
                entity.getStatus(),
                meta.templateType(),
                meta.parentMenuId(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private boolean hasMetaEnvelope(String columnsJson) {
        if (columnsJson == null || columnsJson.isBlank()) {
            return false;
        }
        try {
            JsonNode root = objectMapper.readTree(columnsJson);
            return root != null && root.isObject();
        } catch (Exception ignored) {
            return false;
        }
    }

    private List<CodegenColumnSpec> normalizeColumns(List<CodegenColumnSpec> rawColumns) {
        if (rawColumns == null || rawColumns.isEmpty()) {
            return List.of();
        }
        List<CodegenColumnSpec> normalized = new ArrayList<>(rawColumns.size());
        for (CodegenColumnSpec col : rawColumns) {
            if (col == null) {
                continue;
            }
            String dictType = (col.dictType() == null || col.dictType().isBlank()) ? null : col.dictType().trim();
            List<String> options = col.options() == null ? List.of() : col.options().stream()
                    .filter(opt -> opt != null && !opt.isBlank())
                    .map(String::trim)
                    .toList();
            normalized.add(new CodegenColumnSpec(
                    col.columnName(),
                    col.fieldName(),
                    col.javaType(),
                    col.sqlTypeMysql(),
                    col.sqlTypePg(),
                    col.label(),
                    col.required(),
                    col.searchable(),
                    col.listVisible(),
                    col.formComponent(),
                    dictType,
                    options
            ));
        }
        return List.copyOf(normalized);
    }

    private BlueprintMeta extractMeta(String columnsJson) {
        if (columnsJson == null || columnsJson.isBlank()) {
            return new BlueprintMeta("CRUD", 0L);
        }
        try {
            JsonNode root = objectMapper.readTree(columnsJson);
            if (root != null && root.isObject()) {
                String templateType = normalizeTemplateType(root.path("templateType").asString("CRUD"));
                long parentMenuId = Math.max(0L, root.path("parentMenuId").asLong(0L));
                return new BlueprintMeta(templateType, parentMenuId);
            }
        } catch (Exception ignored) {
            return new BlueprintMeta("CRUD", 0L);
        }
        return new BlueprintMeta("CRUD", 0L);
    }

    private String serializeColumnsWithMeta(List<CodegenColumnSpec> columns, String templateType, long parentMenuId) {
        if ("CRUD".equals(templateType) && parentMenuId == 0L) {
            return serializeColumns(columns);
        }
        try {
            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("templateType", templateType);
            wrapper.put("parentMenuId", parentMenuId);
            wrapper.put("columns", columns);
            return objectMapper.writeValueAsString(wrapper);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "序列化蓝图配置失败: " + ex.getMessage(), ex);
        }
    }

    private String normalizeTemplateType(String raw) {
        if (raw == null || raw.isBlank()) {
            return "CRUD";
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("CRUD", "TREE", "MASTER_DETAIL").contains(norm)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "不支持的代码生成模板类型: " + raw + "（仅支持 CRUD / TREE / MASTER_DETAIL）");
        }
        return norm;
    }

    private long normalizeParentMenuId(Long raw) {
        return raw == null || raw < 0L ? 0L : raw;
    }

    private record BlueprintMeta(String templateType, long parentMenuId) {
    }

    private List<CodegenColumnSpec> resolveColumns(List<CodegenColumnSpec> explicitColumns, String columnsJson) {
        if (explicitColumns != null && !explicitColumns.isEmpty()) {
            return explicitColumns;
        }
        if (columnsJson != null && !columnsJson.isBlank()) {
            return parseColumnsStrictly(columnsJson);
        }
        throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "必须提供 columns 或 columnsJson 字段列表");
    }

    private List<CodegenColumnSpec> parseColumnsStrictly(String columnsJson) {
        try {
            JsonNode root = objectMapper.readTree(columnsJson);
            JsonNode arrayNode = root.isArray() ? root : root.path("columns");
            if (!arrayNode.isArray()) {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "columnsJson 必须是字段数组 JSON");
            }
            List<CodegenColumnSpec> cols = new ArrayList<>();
            for (JsonNode node : arrayNode) {
                cols.add(objectMapper.treeToValue(node, CodegenColumnSpec.class));
            }
            return List.copyOf(cols);
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "解析蓝图 columnsJson 失败: " + ex.getMessage(), ex);
        }
    }

    private List<CodegenColumnSpec> parseColumnsSafe(String columnsJson) {
        if (columnsJson == null || columnsJson.isBlank()) {
            return List.of();
        }
        try {
            return parseColumnsStrictly(columnsJson);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private String serializeColumns(List<CodegenColumnSpec> columns) {
        try {
            return objectMapper.writeValueAsString(columns);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "序列化字段列失败: " + ex.getMessage(), ex);
        }
    }

    private String normalizeAuthor(String author) {
        return (author == null || author.isBlank()) ? "BootFather Codegen" : author.trim();
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_STATUSES.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不支持的蓝图状态: " + status);
        }
        return normalized;
    }

    private String nonBlankOr(String candidate, String fallback) {
        return (candidate != null && !candidate.isBlank()) ? candidate.trim() : fallback;
    }

    private String requireTrimmed(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    public record SaveBlueprintCommand(
            String blueprintCode,
            String moduleName,
            String packageName,
            String entityName,
            String tableName,
            String businessTitle,
            String permissionPrefix,
            String author,
            String columnsJson,
            List<CodegenColumnSpec> columns,
            String status,
            String templateType,
            Long parentMenuId
    ) {
        public SaveBlueprintCommand(String blueprintCode,
                                    String moduleName,
                                    String packageName,
                                    String entityName,
                                    String tableName,
                                    String businessTitle,
                                    String permissionPrefix,
                                    String author,
                                    String columnsJson,
                                    List<CodegenColumnSpec> columns,
                                    String status) {
            this(blueprintCode, moduleName, packageName, entityName, tableName, businessTitle,
                    permissionPrefix, author, columnsJson, columns, status, null, null);
        }
    }

    public record AiDraftBlueprintCommand(
            String requirement,
            String moduleName,
            String packageName,
            String providerCode
    ) {
    }

    public record BlueprintView(
            Long id,
            String blueprintCode,
            String moduleName,
            String packageName,
            String entityName,
            String tableName,
            String businessTitle,
            String permissionPrefix,
            String author,
            String columnsJson,
            List<CodegenColumnSpec> columns,
            String status,
            String templateType,
            Long parentMenuId,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record ZipDownloadBundle(String fileName, byte[] bytes) {
    }
}
