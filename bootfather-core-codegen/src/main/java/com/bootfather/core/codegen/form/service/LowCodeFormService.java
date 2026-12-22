package com.bootfather.core.codegen.form.service;

import cn.idev.excel.FastExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.codegen.form.domain.LowCodeFormSchemaEntity;
import com.bootfather.core.codegen.form.domain.LowCodeFormSubmissionEntity;
import com.bootfather.core.codegen.form.mapper.LowCodeFormSchemaMapper;
import com.bootfather.core.codegen.form.mapper.LowCodeFormSubmissionMapper;
import com.bootfather.core.codegen.form.model.AiFormGenerateRequest;
import com.bootfather.core.codegen.form.model.FormFieldSpec;
import com.bootfather.core.codegen.form.model.FormSchemaDsl;
import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.framework.api.PageResult;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.excel.ExcelCellSecurity;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.FormWorkflowTriggerSeam;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 轻量化 JSON Schema 动态表单引擎核心领域服务。
 *
 * <p>提供表单 Schema CRUD、自然语言 AI 生成表单 DSL、提交数据强校验入库、可选审批流自动联动
 * （通过 {@link FormWorkflowTriggerSeam} 保持可逆插件解耦）及分页检索能力。</p>
 */
@Service
public class LowCodeFormService {

    private static final Set<String> ALLOWED_STATUSES = Set.of("ACTIVE", "DRAFT", "DISABLED");
    private static final Pattern SAFE_WORKFLOW_PROCESS_CODE_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{2,64}$");
    private static final int MAX_EXPORT_SUBMISSIONS = 5000;
    private static final int MAX_SUBMISSION_JSON_CHARS = 1_000_000;

    private final LowCodeFormSchemaMapper formSchemaMapper;
    private final LowCodeFormSubmissionMapper submissionMapper;
    private final FormSubmissionValidator validator;
    private final NaturalLanguageSchemaParser nlParser;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<FormWorkflowTriggerSeam> workflowTriggerProvider;

    public LowCodeFormService(LowCodeFormSchemaMapper formSchemaMapper,
                              LowCodeFormSubmissionMapper submissionMapper,
                              FormSubmissionValidator validator,
                              NaturalLanguageSchemaParser nlParser,
                              ObjectMapper objectMapper) {
        this(formSchemaMapper, submissionMapper, validator, nlParser, objectMapper, null);
    }

    @Autowired
    public LowCodeFormService(LowCodeFormSchemaMapper formSchemaMapper,
                              LowCodeFormSubmissionMapper submissionMapper,
                              FormSubmissionValidator validator,
                              NaturalLanguageSchemaParser nlParser,
                              ObjectMapper objectMapper,
                              ObjectProvider<FormWorkflowTriggerSeam> workflowTriggerProvider) {
        this.formSchemaMapper = formSchemaMapper;
        this.submissionMapper = submissionMapper;
        this.validator = validator;
        this.nlParser = nlParser;
        this.objectMapper = objectMapper;
        this.workflowTriggerProvider = workflowTriggerProvider;
    }

    public List<FormSchemaView> listForms(String keyword) {
        LambdaQueryWrapper<LowCodeFormSchemaEntity> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(LowCodeFormSchemaEntity::getFormCode, kw)
                    .or().like(LowCodeFormSchemaEntity::getFormName, kw)
                    .or().like(LowCodeFormSchemaEntity::getDescription, kw));
        }
        wrapper.orderByDesc(LowCodeFormSchemaEntity::getUpdatedAt, LowCodeFormSchemaEntity::getId);
        return formSchemaMapper.selectList(wrapper).stream()
                .map(this::toFormView)
                .toList();
    }

    public FormSchemaView getForm(Long id) {
        return toFormView(requireForm(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public FormSchemaView createForm(SaveFormCommand command) {
        String formCode = requireTrimmed(command.formCode(), "formCode 不能为空");
        String formName = requireTrimmed(command.formName(), "formName 不能为空");
        Long dup = formSchemaMapper.selectCount(new LambdaQueryWrapper<LowCodeFormSchemaEntity>()
                .eq(LowCodeFormSchemaEntity::getFormCode, formCode));
        if (dup != null && dup > 0) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_CONFLICT, "动态表单编码已存在: " + formCode);
        }

        String description = command.description() == null ? "" : command.description().trim();
        FormSchemaDsl dsl = resolveAndValidateSchema(formCode, formName, description, command.fields(), command.schemaJson());

        LowCodeFormSchemaEntity entity = new LowCodeFormSchemaEntity();
        entity.setFormCode(dsl.formCode());
        entity.setFormName(dsl.formName());
        entity.setDescription(dsl.description());
        entity.setSchemaJson(serializeSchema(dsl));
        entity.setStatus(normalizeStatus(command.status()));
        entity.setSubmissionCount(0);
        entity.setWorkflowProcessCode(normalizeWorkflowProcessCode(command.workflowProcessCode()));
        formSchemaMapper.insert(entity);
        return toFormView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public FormSchemaView updateForm(Long id, SaveFormCommand command) {
        LowCodeFormSchemaEntity entity = requireForm(id);
        String nextName = (command.formName() != null && !command.formName().isBlank())
                ? command.formName().trim() : entity.getFormName();
        String nextDesc = command.description() != null ? command.description().trim() : entity.getDescription();

        if ((command.fields() != null && !command.fields().isEmpty())
                || (command.schemaJson() != null && !command.schemaJson().isBlank())) {
            FormSchemaDsl dsl = resolveAndValidateSchema(
                    entity.getFormCode(), nextName, nextDesc, command.fields(), command.schemaJson());
            entity.setSchemaJson(serializeSchema(dsl));
        } else {
            // Keep existing fields while synchronizing updated formName / description inside schemaJson
            List<FormFieldSpec> existingFields = parseFieldsSafe(entity.getSchemaJson());
            FormSchemaDsl synced = new FormSchemaDsl(entity.getFormCode(), nextName, nextDesc, existingFields);
            validator.validateSchema(synced);
            entity.setSchemaJson(serializeSchema(synced));
        }

        entity.setFormName(nextName);
        entity.setDescription(nextDesc);
        if (command.status() != null && !command.status().isBlank()) {
            entity.setStatus(normalizeStatus(command.status()));
        }
        if (command.workflowProcessCode() != null) {
            entity.setWorkflowProcessCode(normalizeWorkflowProcessCode(command.workflowProcessCode()));
        }
        formSchemaMapper.updateById(entity);
        return toFormView(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteForm(Long id) {
        LowCodeFormSchemaEntity entity = requireForm(id);
        formSchemaMapper.deleteById(entity.getId());
    }

    /**
     * 基于自然语言业务描述生成标准 {@link FormSchemaDsl}（优先真实大模型，离线默认走确定性双语解析引擎）。
     *
     * @param subject 当前登录主体
     * @param request 自然语言生成请求
     * @return 合规表单 DSL
     */
    public FormSchemaDsl generateFormByNaturalLanguage(AuthSubject subject, AiFormGenerateRequest request) {
        if (request == null || request.requirement() == null || request.requirement().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "自然语言需求描述 requirement 不能为空");
        }
        return nlParser.parseToFormSchema(
                request.requirement(),
                request.formCode(),
                request.formName(),
                request.providerCode(),
                request.modelName(),
                subject
        );
    }

    /**
     * 校验并持久化动态表单提交数据，同时原子递增表单 {@code submissionCount}。
     *
     * @param subject 当前登录提交主体
     * @param formId  目标表单 ID
     * @param data    业务字段键值对
     * @return 落库后的提交记录视图
     */
    @Transactional(rollbackFor = Exception.class)
    public FormSubmissionView submitForm(AuthSubject subject, Long formId, Map<String, Object> data) {
        LowCodeFormSchemaEntity form = requireForm(formId);
        // 仅 ACTIVE 已发布状态的表单允许提交，DRAFT 草稿与 DISABLED 停用表单一律拒收
        if (!"ACTIVE".equalsIgnoreCase(form.getStatus())) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "仅已启用（ACTIVE）的动态表单接受新提交，当前状态: " + form.getStatus());
        }
        FormSchemaDsl dsl = parseSchemaDsl(form);
        validator.validateSubmission(dsl, data);

        // 仅持久化当前表单 DSL 已声明的合法字段，阻断未知/超大冗余载荷注入 dataJson
        Map<String, Object> safeData = new LinkedHashMap<>();
        if (data != null && dsl.fields() != null) {
            for (FormFieldSpec field : dsl.fields()) {
                if (field != null && field.fieldKey() != null && data.containsKey(field.fieldKey())) {
                    safeData.put(field.fieldKey(), data.get(field.fieldKey()));
                }
            }
        }
        String dataJson = serializeObject(safeData);
        if (dataJson.length() > MAX_SUBMISSION_JSON_CHARS) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "动态表单提交载荷超出安全上限（最大 1,000,000 字符）");
        }
        Long submitterId = subject == null || subject.userId() == null ? 0L : subject.userId();
        String submitterName = resolveSubmitterName(subject);

        String workflowInstanceNo = "";
        String processCode = form.getWorkflowProcessCode();
        if (processCode != null && !processCode.isBlank() && workflowTriggerProvider != null) {
            FormWorkflowTriggerSeam triggerSeam = workflowTriggerProvider.getIfAvailable();
            if (triggerSeam != null) {
                Optional<String> triggered = triggerSeam.startFormApproval(
                        submitterId,
                        submitterName,
                        processCode.trim(),
                        form.getFormName() + " - " + submitterName,
                        dataJson
                );
                workflowInstanceNo = triggered.orElse("");
            }
        }

        LowCodeFormSubmissionEntity submission = new LowCodeFormSubmissionEntity();
        submission.setFormId(form.getId());
        submission.setFormCode(form.getFormCode());
        submission.setDataJson(dataJson);
        submission.setSubmitterId(submitterId);
        submission.setSubmitterName(submitterName);
        submission.setWorkflowInstanceNo(workflowInstanceNo);
        submissionMapper.insert(submission);

        // 采用数据库原子 SQL 自增，避免并发填报时的读改写丢计数
        formSchemaMapper.incrementSubmissionCount(form.getId());

        return toSubmissionView(submission);
    }

    public PageResult<FormSubmissionView> pageSubmissions(Long formId, PageQuery query) {
        return pageSubmissions(null, formId, query);
    }

    public PageResult<FormSubmissionView> pageSubmissions(AuthSubject subject, Long formId, PageQuery query) {
        requireForm(formId);
        PageQuery safeQuery = query == null ? new PageQuery() : query;
        LambdaQueryWrapper<LowCodeFormSubmissionEntity> wrapper = new LambdaQueryWrapper<LowCodeFormSubmissionEntity>()
                .eq(LowCodeFormSubmissionEntity::getFormId, formId);
        // 仅具备 lowcode:form:write 或管理员角色者可查看全租户提交记录，普通填报用户仅限查看本人提交，防跨用户 IDOR
        if (subject != null && !canAccessAllSubmissions(subject)) {
            wrapper.eq(LowCodeFormSubmissionEntity::getSubmitterId, subject.userId());
        }
        if (safeQuery.getKeyword() != null && !safeQuery.getKeyword().isBlank()) {
            String kw = safeQuery.getKeyword().trim();
            wrapper.and(w -> w.like(LowCodeFormSubmissionEntity::getSubmitterName, kw)
                    .or().like(LowCodeFormSubmissionEntity::getDataJson, kw));
        }
        wrapper.orderByDesc(LowCodeFormSubmissionEntity::getCreatedAt, LowCodeFormSubmissionEntity::getId);
        Page<LowCodeFormSubmissionEntity> page = submissionMapper.selectPage(
                new Page<>(safeQuery.getPage(), safeQuery.getPageSize()), wrapper);
        return PageResult.from(page, this::toSubmissionView);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteSubmission(Long submissionId) {
        LowCodeFormSubmissionEntity submission = submissionMapper.selectById(submissionId);
        if (submission == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "表单提交记录不存在: " + submissionId);
        }
        int deleted = submissionMapper.deleteById(submissionId);
        if (deleted > 0) {
            formSchemaMapper.decrementSubmissionCount(submission.getFormId());
        }
    }

    /**
     * 使用 FastExcel 将指定动态表单的提交记录导出为 {@code .xlsx} 字节数组（保留单参重载向后兼容）。
     *
     * @param formId 目标动态表单 ID
     * @return 标准 Excel 文件字节数组
     */
    public byte[] exportSubmissionsExcel(Long formId) {
        return exportSubmissionsExcel(null, formId);
    }

    /**
     * 按权限范围导出动态表单提交记录至 FastExcel ({@code .xlsx})：普通填报用户仅限导出本人记录，防越权批量拖库。
     *
     * @param subject 当前登录认证主体
     * @param formId  目标动态表单 ID
     * @return 标准 Excel 文件字节数组
     */
    public byte[] exportSubmissionsExcel(AuthSubject subject, Long formId) {
        LowCodeFormSchemaEntity form = requireForm(formId);
        List<FormFieldSpec> fields = parseFieldsSafe(form.getSchemaJson());

        LambdaQueryWrapper<LowCodeFormSubmissionEntity> wrapper = new LambdaQueryWrapper<LowCodeFormSubmissionEntity>()
                .eq(LowCodeFormSubmissionEntity::getFormId, formId);
        if (subject != null && !canAccessAllSubmissions(subject)) {
            wrapper.eq(LowCodeFormSubmissionEntity::getSubmitterId, subject.userId());
        }
        wrapper.orderByDesc(LowCodeFormSubmissionEntity::getCreatedAt, LowCodeFormSubmissionEntity::getId);
        Page<LowCodeFormSubmissionEntity> requestPage = new Page<>(1, MAX_EXPORT_SUBMISSIONS, false);
        requestPage.setMaxLimit((long) MAX_EXPORT_SUBMISSIONS);
        Page<LowCodeFormSubmissionEntity> page = submissionMapper.selectPage(requestPage, wrapper);

        List<List<String>> head = new ArrayList<>();
        head.add(List.of("提交ID"));
        head.add(List.of("提交人"));
        head.add(List.of("提交时间"));
        for (FormFieldSpec field : fields) {
            String title = (field.label() == null || field.label().isBlank()) ? field.fieldKey() : field.label();
            head.add(List.of(neutralizeExcelFormula(title)));
        }

        List<List<Object>> rows = new ArrayList<>();
        List<LowCodeFormSubmissionEntity> records = page == null || page.getRecords() == null
                ? List.of() : page.getRecords();
        for (LowCodeFormSubmissionEntity sub : records) {
            Map<String, Object> data = parseDataMapSafe(sub.getDataJson());
            List<Object> row = new ArrayList<>(fields.size() + 3);
            row.add(sub.getId() == null ? "" : String.valueOf(sub.getId()));
            row.add(neutralizeExcelFormula(sub.getSubmitterName() == null ? "" : sub.getSubmitterName()));
            row.add(sub.getCreatedAt() == null ? "" : sub.getCreatedAt().toString());
            for (FormFieldSpec field : fields) {
                Object val = data.get(field.fieldKey());
                row.add(neutralizeExcelFormula(val == null ? "" : String.valueOf(val)));
            }
            rows.add(row);
        }

        String rawSheet = form.getFormName() == null || form.getFormName().isBlank()
                ? form.getFormCode() : form.getFormName();
        String safeSheet = sanitizeExcelSheetName(rawSheet);

        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            FastExcel.write(out)
                    .head(head)
                    .sheet(safeSheet)
                    .doWrite(rows);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new BootFatherException(
                    StandardErrorCode.INTERNAL_ERROR, "导出动态表单提交数据 Excel 失败: " + ex.getMessage(), ex);
        }
    }

    private boolean canAccessAllSubmissions(AuthSubject subject) {
        if (subject == null) {
            return false;
        }
        if (subject.isPlatformSuperAdmin()) {
            return true;
        }
        if (subject.roles() != null) {
            for (String role : subject.roles()) {
                if ("SUPER_ADMIN".equalsIgnoreCase(role) || "TENANT_ADMIN".equalsIgnoreCase(role)) {
                    return true;
                }
            }
        }
        return subject.permissions() != null && subject.permissions().contains("lowcode:form:write");
    }

    private LowCodeFormSchemaEntity requireForm(Long id) {
        LowCodeFormSchemaEntity entity = formSchemaMapper.selectById(id);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "动态表单不存在: " + id);
        }
        return entity;
    }

    private FormSchemaDsl resolveAndValidateSchema(String formCode,
                                                   String formName,
                                                   String description,
                                                   List<FormFieldSpec> explicitFields,
                                                   String rawSchemaJson) {
        List<FormFieldSpec> fields;
        if (explicitFields != null && !explicitFields.isEmpty()) {
            fields = explicitFields;
        } else if (rawSchemaJson != null && !rawSchemaJson.isBlank()) {
            fields = parseFieldsStrictly(rawSchemaJson);
        } else {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "必须提供 schemaJson 或 fields 字段定义");
        }
        FormSchemaDsl dsl = new FormSchemaDsl(formCode, formName, description == null ? "" : description, fields);
        validator.validateSchema(dsl);
        return dsl;
    }

    private List<FormFieldSpec> parseFieldsStrictly(String rawSchemaJson) {
        try {
            JsonNode root = objectMapper.readTree(rawSchemaJson);
            JsonNode arrayNode = root.isArray() ? root : root.path("fields");
            if (!arrayNode.isArray()) {
                throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED, "schemaJson 必须包含 fields 数组");
            }
            List<FormFieldSpec> result = new ArrayList<>();
            for (JsonNode node : arrayNode) {
                result.add(objectMapper.treeToValue(node, FormFieldSpec.class));
            }
            return result;
        } catch (BootFatherException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.VALIDATION_FAILED,
                    "解析表单 schemaJson 失败: " + ex.getMessage(), ex);
        }
    }

    private List<FormFieldSpec> parseFieldsSafe(String rawSchemaJson) {
        if (rawSchemaJson == null || rawSchemaJson.isBlank()) {
            return List.of();
        }
        try {
            return parseFieldsStrictly(rawSchemaJson);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private FormSchemaDsl parseSchemaDsl(LowCodeFormSchemaEntity form) {
        List<FormFieldSpec> fields = parseFieldsStrictly(form.getSchemaJson());
        return new FormSchemaDsl(form.getFormCode(), form.getFormName(), form.getDescription(), fields);
    }

    private FormSchemaView toFormView(LowCodeFormSchemaEntity entity) {
        return new FormSchemaView(
                entity.getId(),
                entity.getFormCode(),
                entity.getFormName(),
                entity.getDescription(),
                entity.getSchemaJson(),
                parseFieldsSafe(entity.getSchemaJson()),
                entity.getStatus(),
                entity.getSubmissionCount() == null ? 0 : entity.getSubmissionCount(),
                entity.getWorkflowProcessCode() == null ? "" : entity.getWorkflowProcessCode(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private FormSubmissionView toSubmissionView(LowCodeFormSubmissionEntity entity) {
        Map<String, Object> parsedData = parseDataMapSafe(entity.getDataJson());
        return new FormSubmissionView(
                entity.getId(),
                entity.getFormId(),
                entity.getFormCode(),
                entity.getDataJson(),
                parsedData,
                entity.getSubmitterId(),
                entity.getSubmitterName(),
                entity.getWorkflowInstanceNo() == null ? "" : entity.getWorkflowInstanceNo(),
                entity.getCreatedAt()
        );
    }

    private Map<String, Object> parseDataMapSafe(String dataJson) {
        if (dataJson == null || dataJson.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(dataJson, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private String serializeSchema(FormSchemaDsl dsl) {
        return serializeObject(dsl);
    }

    private String serializeObject(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new BootFatherException(StandardErrorCode.INTERNAL_ERROR, "JSON 序列化失败: " + ex.getMessage(), ex);
        }
    }

    private String resolveSubmitterName(AuthSubject subject) {
        if (subject == null) {
            return "anonymous";
        }
        if (subject.displayName() != null && !subject.displayName().isBlank()) {
            return subject.displayName();
        }
        return subject.username() == null ? "unknown" : subject.username();
    }

    /**
     * 规范化 Excel Sheet 名称：清理 POI 禁止字符（{@code : \ / ? * [ ]}）、剥离首尾单引号、
     * 截断至 31 字符并在结果为空时安全回退 {@code Submissions}。
     *
     * @param rawName 原始表单名称
     * @return 合规的 Excel Sheet 名称
     */
    public static String sanitizeExcelSheetName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "Submissions";
        }
        String cleaned = rawName.replaceAll("[\\\\/?*\\[\\]:]", "_").trim();
        cleaned = stripEdgeSingleQuotes(cleaned);
        if (cleaned.length() > 31) {
            cleaned = cleaned.substring(0, 31).trim();
            cleaned = stripEdgeSingleQuotes(cleaned);
        }
        return cleaned.isBlank() ? "Submissions" : cleaned;
    }

    private static String stripEdgeSingleQuotes(String value) {
        String result = value;
        while (result.startsWith("'")) {
            result = result.substring(1).trim();
        }
        while (result.endsWith("'")) {
            result = result.substring(0, result.length() - 1).trim();
        }
        return result;
    }

    private String normalizeWorkflowProcessCode(String rawProcessCode) {
        if (rawProcessCode == null || rawProcessCode.isBlank()) {
            return "";
        }
        String trimmed = rawProcessCode.trim();
        if (!SAFE_WORKFLOW_PROCESS_CODE_PATTERN.matcher(trimmed).matches()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST,
                    "非法的关联审批流程编码 workflowProcessCode（仅允许 2-64 位字母数字及 _/-）: " + rawProcessCode);
        }
        return trimmed;
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_STATUSES.contains(normalized)) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "不支持的表单状态: " + status);
        }
        return normalized;
    }

    private String requireTrimmed(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, message);
        }
        return value.trim();
    }

    /**
     * 中和 Excel 公式注入（CSV/Spreadsheet Injection）：对前导空白后以 {@code = + - @ \t \r} 开头的内容加单引号前缀。
     */
    private String neutralizeExcelFormula(String raw) {
        return ExcelCellSecurity.neutralizeFormula(raw);
    }

    public record SaveFormCommand(
            String formCode,
            String formName,
            String description,
            String schemaJson,
            List<FormFieldSpec> fields,
            String status,
            String workflowProcessCode
    ) {
        public SaveFormCommand(String formCode,
                               String formName,
                               String description,
                               String schemaJson,
                               List<FormFieldSpec> fields,
                               String status) {
            this(formCode, formName, description, schemaJson, fields, status, null);
        }
    }

    public record FormSchemaView(
            Long id,
            String formCode,
            String formName,
            String description,
            String schemaJson,
            List<FormFieldSpec> fields,
            String status,
            int submissionCount,
            String workflowProcessCode,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record FormSubmissionView(
            Long id,
            Long formId,
            String formCode,
            String dataJson,
            Map<String, Object> data,
            Long submitterId,
            String submitterName,
            String workflowInstanceNo,
            LocalDateTime createdAt
    ) {
    }
}
