package com.bootfather.core.codegen;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.codegen.form.domain.LowCodeFormSchemaEntity;
import com.bootfather.core.codegen.form.domain.LowCodeFormSubmissionEntity;
import com.bootfather.core.codegen.form.mapper.LowCodeFormSchemaMapper;
import com.bootfather.core.codegen.form.mapper.LowCodeFormSubmissionMapper;
import com.bootfather.core.codegen.form.model.FormFieldSpec;
import com.bootfather.core.codegen.form.model.FormSchemaDsl;
import com.bootfather.core.codegen.form.service.FormSubmissionValidator;
import com.bootfather.core.codegen.form.service.LowCodeFormService;
import com.bootfather.core.codegen.form.service.NaturalLanguageSchemaParser;
import com.bootfather.core.codegen.generator.domain.CodegenBlueprintEntity;
import com.bootfather.core.codegen.generator.mapper.CodegenBlueprintMapper;
import com.bootfather.core.codegen.generator.model.CodegenBlueprintDraft;
import com.bootfather.core.codegen.generator.model.CodegenColumnSpec;
import com.bootfather.core.codegen.generator.model.GeneratedCodeFile;
import com.bootfather.core.codegen.generator.service.CodegenService;
import com.bootfather.core.codegen.generator.service.CodegenTemplateEngine;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.FormWorkflowTriggerSeam;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Stage 7 双模低代码单元测试（含自然语言表单解析、提交强校验与 JDK 21 真实 javac 编译生成源码门禁）。
 */
class CodegenAndFormUnitTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final FormSubmissionValidator validator = new FormSubmissionValidator();
    private final NaturalLanguageSchemaParser nlParser = new NaturalLanguageSchemaParser(validator, objectMapper);
    private final CodegenTemplateEngine templateEngine = new CodegenTemplateEngine();
    private final CodegenService codegenService = new CodegenService(
            null, null, templateEngine, nlParser, objectMapper);

    @Test
    @DisplayName("Chinese NL requirement extracts typed FormSchemaDsl and validator enforces all constraints")
    void naturalLanguageFormGenerationAndStrictValidation() {
        String requirement = "设计一个企业资产领用申请表，包含领用人姓名、资产名称、资产编号、领用数量(1-50)、"
                + "领用部门(研发工程中心/财务合规中心/产品运营中心)、联系电话、联系邮箱、领用日期、是否加急和备注说明";

        FormSchemaDsl dsl = nlParser.parseToFormSchema(requirement, null, null, null, null, null);

        assertThat(dsl.formCode()).isEqualTo("asset-requisition");
        assertThat(dsl.formName()).contains("资产领用");
        assertThat(dsl.fields()).hasSizeGreaterThanOrEqualTo(9);

        Map<String, FormFieldSpec> byType = new LinkedHashMap<>();
        for (FormFieldSpec field : dsl.fields()) {
            byType.putIfAbsent(field.fieldType(), field);
        }
        assertThat(byType).containsKeys("TEXT", "NUMBER", "SELECT", "PHONE", "EMAIL", "DATE", "SWITCH", "TEXTAREA");

        FormFieldSpec qtyField = byType.get("NUMBER");
        assertThat(qtyField.min()).isEqualTo(1.0);
        assertThat(qtyField.max()).isEqualTo(50.0);

        FormFieldSpec deptField = byType.get("SELECT");
        assertThat(deptField.options()).containsExactly("研发工程中心", "财务合规中心", "产品运营中心");

        // Build a valid payload dynamically matching every generated field
        Map<String, Object> validData = new LinkedHashMap<>();
        for (FormFieldSpec field : dsl.fields()) {
            switch (field.fieldType()) {
                case "TEXT" -> validData.put(field.fieldKey(), "张三测试数据");
                case "TEXTAREA" -> validData.put(field.fieldKey(), "用于研发中心季度压测项目");
                case "NUMBER" -> validData.put(field.fieldKey(), 5);
                case "SELECT" -> validData.put(field.fieldKey(), field.options().get(0));
                case "PHONE" -> validData.put(field.fieldKey(), "13800138000");
                case "EMAIL" -> validData.put(field.fieldKey(), "zhangsan@bootfather.com");
                case "DATE" -> validData.put(field.fieldKey(), "2026-12-03");
                case "SWITCH" -> validData.put(field.fieldKey(), true);
                default -> validData.put(field.fieldKey(), "ok");
            }
        }
        assertThatCode(() -> validator.validateSubmission(dsl, validData)).doesNotThrowAnyException();

        // 1. Missing required text field -> VALIDATION_FAILED
        Map<String, Object> missingRequired = new LinkedHashMap<>(validData);
        missingRequired.remove(byType.get("TEXT").fieldKey());
        assertValidationFailed(dsl, missingRequired, "必填");

        // 2. Out-of-range number (quantity = 999 > max 50) -> VALIDATION_FAILED
        Map<String, Object> outOfRange = new LinkedHashMap<>(validData);
        outOfRange.put(qtyField.fieldKey(), 999);
        assertValidationFailed(dsl, outOfRange, "不能大于");

        // 3. Invalid phone number -> VALIDATION_FAILED
        Map<String, Object> invalidPhone = new LinkedHashMap<>(validData);
        invalidPhone.put(byType.get("PHONE").fieldKey(), "12345");
        assertValidationFailed(dsl, invalidPhone, "手机号");

        // 4. Invalid enum option -> VALIDATION_FAILED
        Map<String, Object> invalidSelect = new LinkedHashMap<>(validData);
        invalidSelect.put(deptField.fieldKey(), "未授权虚构部门");
        assertValidationFailed(dsl, invalidSelect, "允许选项");

        // 5. Invalid email -> VALIDATION_FAILED
        Map<String, Object> invalidEmail = new LinkedHashMap<>(validData);
        invalidEmail.put(byType.get("EMAIL").fieldKey(), "not-an-email");
        assertValidationFailed(dsl, invalidEmail, "邮箱");
    }

    @Test
    @DisplayName("Generated Java source files compile cleanly with real JDK 21 javac (0 errors) and match BootFather standards")
    void generatedFullStackCodeCompilesWithRealJdk21Javac(@TempDir Path tempDir) throws Exception {
        String requirement = "创建一个项目里程碑管理模块，包含里程碑名称、项目编号、负责人、预算金额、计划天数、"
                + "目标日期、状态(规划中/进行中/已完成)、是否关键节点和备注说明";
        CodegenBlueprintDraft nlDraft = nlParser.parseToCodegenBlueprint(
                requirement, "project", "com.bootfather.biz.project", null, null);

        // Append a LocalDateTime column & Dict column as well to verify every Java/Vue/Dict type compiles cleanly
        List<CodegenColumnSpec> enrichedCols = new ArrayList<>(nlDraft.columns());
        enrichedCols.add(new CodegenColumnSpec(
                "approved_at", "approvedAt", "LocalDateTime", "DATETIME", "TIMESTAMP",
                "审批时间", false, false, false, "DATETIME"
        ));
        enrichedCols.add(new CodegenColumnSpec(
                "priority_level", "priorityLevel", "String", "VARCHAR(32)", "VARCHAR(32)",
                "优先级", false, true, true, "SELECT", "biz_priority", List.of("HIGH", "NORMAL")
        ));
        CodegenBlueprintDraft blueprint = new CodegenBlueprintDraft(
                nlDraft.blueprintCode(),
                nlDraft.moduleName(),
                nlDraft.packageName(),
                nlDraft.entityName(),
                nlDraft.tableName(),
                nlDraft.businessTitle(),
                nlDraft.permissionPrefix(),
                nlDraft.author(),
                List.copyOf(enrichedCols),
                objectMapper.writeValueAsString(enrichedCols),
                "ACTIVE",
                "CRUD",
                8800L
        );

        List<GeneratedCodeFile> files = codegenService.renderFiles(blueprint);
        assertThat(files).hasSize(9);

        // Write all generated .java files to @TempDir and compile with real JDK 21 System JavaCompiler
        List<Path> javaSources = new ArrayList<>();
        GeneratedCodeFile controllerFile = null;
        GeneratedCodeFile vueFile = null;
        GeneratedCodeFile tsFile = null;
        GeneratedCodeFile mysqlSqlFile = null;
        GeneratedCodeFile pgSqlFile = null;

        for (GeneratedCodeFile file : files) {
            assertThat(file.content()).isNotBlank();
            if ("java".equals(file.language())) {
                Path target = tempDir.resolve(file.path());
                Files.createDirectories(target.getParent());
                Files.writeString(target, file.content(), StandardCharsets.UTF_8);
                javaSources.add(target);
                if (file.fileName().endsWith("Controller.java")) {
                    controllerFile = file;
                }
            } else if ("vue".equals(file.language())) {
                vueFile = file;
            } else if ("typescript".equals(file.language())) {
                tsFile = file;
            } else if (file.path().startsWith("sql/mysql/")) {
                mysqlSqlFile = file;
            } else if (file.path().startsWith("sql/postgresql/")) {
                pgSqlFile = file;
            }
        }

        assertThat(javaSources).hasSize(5);
        assertThat(controllerFile).isNotNull();
        assertThat(controllerFile.content())
                .doesNotContain("Mapper")
                .doesNotContain("org.springframework.ai")
                .contains("@SaCheckPermission")
                .contains("@OperationLog(")
                .contains("@DeleteMapping(\"/batch\")")
                .contains("@GetMapping(\"/export\")")
                .contains("ApiResponse<");

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).as("JDK 21 ToolProvider.getSystemJavaCompiler() must be available").isNotNull();

        Path outputClassesDir = tempDir.resolve("compiled-classes");
        Files.createDirectories(outputClassesDir);
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(
                diagnostics, null, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> compilationUnits =
                    fileManager.getJavaFileObjectsFromPaths(javaSources);
            List<String> options = List.of(
                    "-classpath", System.getProperty("java.class.path"),
                    "-d", outputClassesDir.toString(),
                    "--release", "21",
                    "-proc:none"
            );
            Boolean compilationSuccess = compiler.getTask(
                    null, fileManager, diagnostics, options, null, compilationUnits).call();

            List<Diagnostic<? extends JavaFileObject>> errors = diagnostics.getDiagnostics().stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .toList();
            assertThat(errors)
                    .as("Generated Java files must compile with ZERO javac errors: %s", errors)
                    .isEmpty();
            assertThat(compilationSuccess).isTrue();
        }

        // Verify generated Vue 3.5 SFC, TypeScript API client, and dual-DB SQL migrations
        assertThat(vueFile).isNotNull();
        assertThat(vueFile.content())
                .contains("<script setup lang=\"ts\">")
                .contains("defineOptions({ name: '" + blueprint.entityName() + "View' });")
                .contains("v-permission=")
                .contains("<el-select")
                .contains("<DictTag dict-code=\"biz_priority\"")
                .contains("<DictSelect v-model=\"form.priorityLevel\" dict-code=\"biz_priority\"")
                .doesNotContain("dict-type=")
                .doesNotContain("let savedId")
                .contains("handleBatchDelete")
                .contains("handleExportExcel")
                .contains("useI18n")
                .doesNotContain("export default");

        assertThat(tsFile).isNotNull();
        assertThat(tsFile.content())
                .contains("import { http, type PageResult } from '@/utils/http';")
                .contains("batchRemove(")
                .contains("exportExcel(");

        assertThat(mysqlSqlFile).isNotNull();
        assertThat(mysqlSqlFile.content())
                .contains("CREATE TABLE IF NOT EXISTS " + blueprint.tableName())
                .contains("INSERT IGNORE INTO bf_iam_permission")
                .contains(", 0, 8800,");

        assertThat(pgSqlFile).isNotNull();
        assertThat(pgSqlFile.content())
                .contains("CREATE TABLE IF NOT EXISTS " + blueprint.tableName())
                .contains("INSERT INTO bf_iam_permission")
                .contains(", 0, 8800,")
                .contains("ON CONFLICT DO NOTHING");

        // Verify ZIP bundling preserves all 9 non-empty files
        byte[] zipBytes = templateEngine.packageAsZip(files);
        List<String> zipPaths = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                byte[] content = zis.readAllBytes();
                assertThat(content).isNotEmpty();
                zipPaths.add(entry.getName());
            }
        }
        assertThat(zipPaths).hasSize(9);
    }

    @Test
    @DisplayName("TREE and MASTER_DETAIL templates compile cleanly with real JDK 21 javac")
    void treeAndMasterDetailTemplatesCompileCleanly(@TempDir Path tempDir) throws Exception {
        List<CodegenColumnSpec> treeCols = List.of(
                new CodegenColumnSpec("parent_id", "parentId", "Long", "BIGINT", "BIGINT",
                        "父级节点", false, false, true, "NUMBER"),
                new CodegenColumnSpec("category_name", "categoryName", "String", "VARCHAR(64)", "VARCHAR(64)",
                        "分类名称", true, true, true, "INPUT")
        );
        CodegenBlueprintDraft treeDraft = new CodegenBlueprintDraft(
                "asset-category", "asset", "com.bootfather.biz.asset", "AssetCategory",
                "bf_biz_asset_category", "资产分类", "asset:category", "BootFather",
                treeCols, objectMapper.writeValueAsString(treeCols), "ACTIVE", "TREE", 100L);
        List<GeneratedCodeFile> treeFiles = codegenService.renderFiles(treeDraft);
        compileGeneratedJava(treeFiles, tempDir.resolve("tree"));
        assertThat(findFileByExt(treeFiles, ".vue").content())
                .contains("defineOptions({ name: 'AssetCategoryView' });")
                .contains(":tree-props=\"{ children: 'children' }\"")
                .contains("openCreateDialog(row.id)")
                .doesNotContain("let savedId");
        assertThat(findFileByExt(treeFiles, "Controller.java").content())
                .contains("@GetMapping(\"/tree\")");

        List<CodegenColumnSpec> mdCols = List.of(
                new CodegenColumnSpec("order_no", "orderNo", "String", "VARCHAR(64)", "VARCHAR(64)",
                        "采购单号", true, true, true, "INPUT"),
                new CodegenColumnSpec("status", "status", "String", "VARCHAR(32)", "VARCHAR(32)",
                        "状态", true, true, true, "SELECT", null, List.of("DRAFT", "APPROVED"))
        );
        CodegenBlueprintDraft mdDraft = new CodegenBlueprintDraft(
                "purchase-order", "procurement", "com.bootfather.biz.procurement", "PurchaseOrder",
                "bf_biz_purchase_order", "采购单", "procurement:order", "BootFather",
                mdCols, objectMapper.writeValueAsString(mdCols), "ACTIVE", "MASTER_DETAIL", 200L);
        List<GeneratedCodeFile> mdFiles = codegenService.renderFiles(mdDraft);
        compileGeneratedJava(mdFiles, tempDir.resolve("master-detail"));
        assertThat(findFileByExt(mdFiles, ".vue").content())
                .contains("defineOptions({ name: 'PurchaseOrderView' });")
                .contains("let savedId: EntityId;")
                .contains("type=\"expand\"")
                .contains("addDetailRow");
        assertThat(findFileByExt(mdFiles, "Controller.java").content())
                .contains("@GetMapping(\"/{id}/details\")");

        // v1.2.7 hardening: dict column with listVisible=false imports DictSelect but NOT unused DictTag (passes strict vue-tsc TS6133)
        List<CodegenColumnSpec> hiddenDictCols = List.of(
                new CodegenColumnSpec("title", "title", "String", "VARCHAR(64)", "VARCHAR(64)",
                        "标题", true, true, true, "INPUT"),
                new CodegenColumnSpec("category", "category", "String", "VARCHAR(32)", "VARCHAR(32)",
                        "分类", false, false, false, "SELECT", "biz_category", List.of())
        );
        CodegenBlueprintDraft hiddenDictDraft = new CodegenBlueprintDraft(
                "hidden-dict-item", "demo", "com.bootfather.biz.demo", "HiddenDictItem",
                "bf_biz_hidden_dict_item", "隐藏字典项", "demo:item", "BootFather",
                hiddenDictCols, objectMapper.writeValueAsString(hiddenDictCols), "ACTIVE", "CRUD", 100L);
        String hiddenDictVue = findFileByExt(codegenService.renderFiles(hiddenDictDraft), ".vue").content();
        assertThat(hiddenDictVue)
                .contains("import DictSelect from '@/components/DictSelect.vue';")
                .doesNotContain("import DictTag from '@/components/DictTag.vue';");
    }

    @Test
    @DisplayName("LowCodeFormService increments submission_count atomically and exports FastExcel .xlsx")
    void lowCodeFormAtomicIncrementAndExcelExport() throws Exception {
        LowCodeFormSchemaMapper schemaMapper = mock(LowCodeFormSchemaMapper.class);
        LowCodeFormSubmissionMapper subMapper = mock(LowCodeFormSubmissionMapper.class);
        LowCodeFormService formService = new LowCodeFormService(
                schemaMapper, subMapper, validator, nlParser, objectMapper);

        FormSchemaDsl dsl = new FormSchemaDsl("feedback", "意见反馈", "内部反馈表", List.of(
                new FormFieldSpec("title", "标题", "TEXT", true, null, null, null, null, 128, null, null)
        ));
        LowCodeFormSchemaEntity form = new LowCodeFormSchemaEntity();
        form.setId(77L);
        form.setFormCode("feedback");
        form.setFormName("意见反馈");
        form.setStatus("ACTIVE");
        form.setSchemaJson(objectMapper.writeValueAsString(dsl));
        form.setSubmissionCount(3);
        when(schemaMapper.selectById(77L)).thenReturn(form);
        when(schemaMapper.incrementSubmissionCount(77L)).thenReturn(1);

        AuthSubject subject = new AuthSubject(
                10L, "alice", "Alice", 0L, 1L, Set.of(1L), List.of("USER"), List.of(), DataScopeLevel.SELF_ONLY, "WEB");
        formService.submitForm(subject, 77L, Map.of("title", "界面体验建议"));

        verify(schemaMapper).incrementSubmissionCount(77L);
        verify(schemaMapper, never()).updateById(any(LowCodeFormSchemaEntity.class));

        LowCodeFormSubmissionEntity sub = new LowCodeFormSubmissionEntity();
        sub.setId(501L);
        sub.setFormId(77L);
        sub.setFormCode("feedback");
        sub.setSubmitterName("Alice");
        sub.setDataJson("{\"title\":\"界面体验建议\"}");
        sub.setCreatedAt(LocalDateTime.of(2026, 12, 5, 10, 0));
        Page<LowCodeFormSubmissionEntity> page = new Page<>(1, 5000);
        page.setRecords(List.of(sub));
        when(subMapper.selectPage(any(), any())).thenReturn(page);

        byte[] xlsx = formService.exportSubmissionsExcel(77L);
        assertThat(xlsx).isNotEmpty();
        assertThat(xlsx[0]).isEqualTo((byte) 'P');
        assertThat(xlsx[1]).isEqualTo((byte) 'K');
    }

    @Test
    @DisplayName("Dynamic form regex pattern validation, ReDoS defense, workflow binding & Codegen meta persistence")
    void dynamicFormRegexAndWorkflowTriggerAndCodegenMetaPersistence() throws Exception {
        // 1. Regex pattern validation (valid vs mismatch vs invalid syntax vs nested quantifier ReDoS)
        FormSchemaDsl regexDsl = new FormSchemaDsl("asset-tag", "资产编码登记", "正则校验", List.of(
                new FormFieldSpec("assetCode", "资产编号", "TEXT", true, null, null, null,
                        null, 32, null, null, "^AST-[0-9]{4}$")
        ));
        assertThatCode(() -> validator.validateSubmission(regexDsl, Map.of("assetCode", "AST-2026")))
                .doesNotThrowAnyException();
        assertValidationFailed(regexDsl, Map.of("assetCode", "INVALID-99"), "正则表达式");

        FormSchemaDsl badRegexDsl = new FormSchemaDsl("bad-rx", "非法正则", "", List.of(
                new FormFieldSpec("code", "编码", "TEXT", true, null, null, null,
                        null, 32, null, null, "[unclosed")
        ));
        assertThatThrownBy(() -> validator.validateSchema(badRegexDsl))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("正则表达式语法非法");

        FormSchemaDsl redosDsl = new FormSchemaDsl("redos-rx", "回溯风险正则", "", List.of(
                new FormFieldSpec("code", "编码", "TEXT", true, null, null, null,
                        null, 32, null, null, "^(a+)+$")
        ));
        assertThatThrownBy(() -> validator.validateSchema(redosDsl))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("ReDoS");

        // 2. LowCodeFormService triggers FormWorkflowTriggerSeam and persists workflowInstanceNo
        LowCodeFormSchemaMapper schemaMapper = mock(LowCodeFormSchemaMapper.class);
        LowCodeFormSubmissionMapper subMapper = mock(LowCodeFormSubmissionMapper.class);
        FormWorkflowTriggerSeam wfTrigger = mock(FormWorkflowTriggerSeam.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<FormWorkflowTriggerSeam> wfTriggerProvider = mock(ObjectProvider.class);
        when(wfTriggerProvider.getIfAvailable()).thenReturn(wfTrigger);
        when(wfTrigger.startFormApproval(eq(10L), eq("Alice"), eq("expense-countersign"), any(), any()))
                .thenReturn(Optional.of("WF-20261205-FORM01"));

        LowCodeFormService formService = new LowCodeFormService(
                schemaMapper, subMapper, validator, nlParser, objectMapper, wfTriggerProvider);
        LowCodeFormSchemaEntity form = new LowCodeFormSchemaEntity();
        form.setId(88L);
        form.setFormCode("asset-tag");
        form.setFormName("资产编码登记");
        form.setStatus("ACTIVE");
        form.setWorkflowProcessCode("expense-countersign");
        form.setSchemaJson(objectMapper.writeValueAsString(regexDsl));
        when(schemaMapper.selectById(88L)).thenReturn(form);
        when(schemaMapper.incrementSubmissionCount(88L)).thenReturn(1);

        AuthSubject subject = new AuthSubject(
                10L, "alice", "Alice", 0L, 1L, Set.of(1L), List.of("USER"), List.of(), DataScopeLevel.SELF_ONLY, "WEB");
        LowCodeFormService.FormSubmissionView view = formService.submitForm(
                subject, 88L, Map.of("assetCode", "AST-2026"));

        assertThat(view.workflowInstanceNo()).isEqualTo("WF-20261205-FORM01");
        ArgumentCaptor<LowCodeFormSubmissionEntity> subCaptor =
                ArgumentCaptor.forClass(LowCodeFormSubmissionEntity.class);
        verify(subMapper).insert(subCaptor.capture());
        assertThat(subCaptor.getValue().getWorkflowInstanceNo()).isEqualTo("WF-20261205-FORM01");

        // 3. CodegenService preserves dictType, options, and parentMenuId in persisted blueprint and Freemarker output
        CodegenBlueprintMapper bpMapper = mock(CodegenBlueprintMapper.class);
        when(bpMapper.selectCount(any())).thenReturn(0L);
        List<CodegenBlueprintEntity> savedEntities = new ArrayList<>();
        when(bpMapper.insert(any(CodegenBlueprintEntity.class))).thenAnswer(inv -> {
            CodegenBlueprintEntity e = inv.getArgument(0);
            e.setId(991L);
            savedEntities.add(e);
            return 1;
        });
        when(bpMapper.selectById(991L)).thenAnswer(inv -> savedEntities.get(0));

        CodegenService persistedCodegen = new CodegenService(
                bpMapper, null, templateEngine, nlParser, objectMapper);
        List<CodegenColumnSpec> cols = List.of(
                new CodegenColumnSpec("ticket_status", "ticketStatus", "String", "VARCHAR(32)", "VARCHAR(32)",
                        "工单状态", true, true, true, "SELECT", "sys_ticket_status", List.of("OPEN", "CLOSED"))
        );
        CodegenService.BlueprintView bpView = persistedCodegen.createBlueprint(new CodegenService.SaveBlueprintCommand(
                "support-ticket", "support", "com.bootfather.biz.support", "SupportTicket",
                "bf_biz_support_ticket", "客服工单", "support:ticket", "BootFather",
                null, cols, "ACTIVE", "CRUD", 6600L));
        assertThat(bpView.parentMenuId()).isEqualTo(6600L);
        assertThat(bpView.columns().get(0).dictType()).isEqualTo("sys_ticket_status");
        assertThat(bpView.columns().get(0).options()).containsExactly("OPEN", "CLOSED");

        List<GeneratedCodeFile> rendered = persistedCodegen.previewBlueprint(991L);
        assertThat(findFileByExt(rendered, ".vue").content())
                .contains("dict-code=\"sys_ticket_status\"")
                .doesNotContain("dict-type=");
        assertThat(rendered.stream().filter(f -> f.path().startsWith("sql/mysql/")).findFirst().orElseThrow().content())
                .contains(", 0, 6600,");
    }

    @Test
    @DisplayName("P1-1: Reject DRAFT submissions, empty SELECT options, bad SQL types, sanitize Excel sheet, tree cycle & empty detail save")
    void p1HardeningLowCodeFormsAndCodegen() throws Exception {
        // 1. SELECT field with empty options rejected at schema validation
        FormSchemaDsl emptySelectDsl = new FormSchemaDsl("bad-select", "空下拉", "", List.of(
                new FormFieldSpec("dept", "部门", "SELECT", true, null, null, List.of(), null, null, null, null)
        ));
        assertThatThrownBy(() -> validator.validateSchema(emptySelectDsl))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("options");

        // 2. Overlong regex pattern (>256) rejected at schema validation
        FormSchemaDsl overlongRegexDsl = new FormSchemaDsl("long-rx", "超长正则", "", List.of(
                new FormFieldSpec("code", "编码", "TEXT", true, null, null, null, null, 32, null, null,
                        "^" + "a".repeat(260) + "$")
        ));
        assertThatThrownBy(() -> validator.validateSchema(overlongRegexDsl))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("256");

        // 3. DRAFT form rejects submission; updateForm allows clearing description to ""
        LowCodeFormSchemaMapper schemaMapper = mock(LowCodeFormSchemaMapper.class);
        LowCodeFormSubmissionMapper subMapper = mock(LowCodeFormSubmissionMapper.class);
        LowCodeFormService formService = new LowCodeFormService(
                schemaMapper, subMapper, validator, nlParser, objectMapper);
        FormSchemaDsl validDsl = new FormSchemaDsl("draft-form", "草稿表", "旧描述", List.of(
                new FormFieldSpec("title", "标题", "TEXT", true, null, null, null, null, 64, null, null)
        ));
        LowCodeFormSchemaEntity draftForm = new LowCodeFormSchemaEntity();
        draftForm.setId(55L);
        draftForm.setFormCode("draft-form");
        draftForm.setFormName("草稿表");
        draftForm.setDescription("旧描述");
        draftForm.setStatus("DRAFT");
        draftForm.setSchemaJson(objectMapper.writeValueAsString(validDsl));
        when(schemaMapper.selectById(55L)).thenReturn(draftForm);

        AuthSubject user = new AuthSubject(
                10L, "alice", "Alice", 0L, 1L, Set.of(1L), List.of("USER"), List.of(), DataScopeLevel.SELF_ONLY, "WEB");
        assertThatThrownBy(() -> formService.submitForm(user, 55L, Map.of("title", "hello")))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("ACTIVE");

        LowCodeFormService.FormSchemaView clearedDesc = formService.updateForm(55L,
                new LowCodeFormService.SaveFormCommand(null, null, "", null, null, null, null));
        assertThat(clearedDesc.description()).isEmpty();

        // 4. Excel sheet name sanitizer strips edge single quotes, illegal chars, truncates <=31, falls back if blank
        assertThat(LowCodeFormService.sanitizeExcelSheetName("'Q4:Sales/[2026]*?'")).isEqualTo("Q4_Sales__2026___");
        assertThat(LowCodeFormService.sanitizeExcelSheetName("'''")).isEqualTo("Submissions");
        assertThat(LowCodeFormService.sanitizeExcelSheetName("A".repeat(40))).hasSize(31);

        // 5. Codegen SQL type injection blocked
        List<CodegenColumnSpec> badSqlCols = List.of(
                new CodegenColumnSpec("title", "title", "String", "VARCHAR(64); DROP TABLE bf_iam_user--",
                        "VARCHAR(64)", "标题", true, true, true, "INPUT")
        );
        CodegenBlueprintDraft badSqlDraft = new CodegenBlueprintDraft(
                "bad-sql", "demo", "com.bootfather.biz.demo", "DemoItem",
                "bf_biz_demo_item", "演示", "demo:item", "BootFather",
                badSqlCols, objectMapper.writeValueAsString(badSqlCols), "ACTIVE", "CRUD", 0L);
        assertThatThrownBy(() -> templateEngine.validateBlueprint(badSqlDraft))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("非法 MySQL 字段类型");

        // 6. Generated TREE Service contains visited cycle guard & MASTER_DETAIL Vue saves empty detailItems in edit mode
        List<CodegenColumnSpec> treeCols = List.of(
                new CodegenColumnSpec("parent_id", "parentId", "Long", "BIGINT", "BIGINT",
                        "父节点", false, false, true, "NUMBER"),
                new CodegenColumnSpec("node_name", "nodeName", "String", "VARCHAR(64)", "VARCHAR(64)",
                        "名称", true, true, true, "INPUT")
        );
        List<GeneratedCodeFile> treeRendered = templateEngine.renderAll(new CodegenBlueprintDraft(
                "cycle-tree", "demo", "com.bootfather.biz.demo", "CycleNode",
                "bf_biz_cycle_node", "节点", "demo:node", "BootFather",
                treeCols, objectMapper.writeValueAsString(treeCols), "ACTIVE", "TREE", 0L));
        assertThat(findFileByExt(treeRendered, "Service.java").content())
                .contains("Set<Long> visited")
                .contains("!visited.add(entity.getId())");

        List<CodegenColumnSpec> mdCols = List.of(
                new CodegenColumnSpec("code", "code", "String", "VARCHAR(32)", "VARCHAR(32)",
                        "编码", true, true, true, "INPUT")
        );
        List<GeneratedCodeFile> mdRendered = templateEngine.renderAll(new CodegenBlueprintDraft(
                "md-clear", "demo", "com.bootfather.biz.demo", "OrderDoc",
                "bf_biz_order_doc", "单据", "demo:order", "BootFather",
                mdCols, objectMapper.writeValueAsString(mdCols), "ACTIVE", "MASTER_DETAIL", 0L));
        assertThat(findFileByExt(mdRendered, ".vue").content())
                .contains("if (isEditMode.value || detailItems.value.length > 0)");
    }

    @Test
    @DisplayName("v1.2.2 hardening: rejects bad permissionPrefix, duplicate/base fields, and sanitizes Excel sheet name")
    void v122CodegenHardeningBlocksInjectionAndSanitizesSheetName() throws Exception {
        List<CodegenColumnSpec> validCols = List.of(
                new CodegenColumnSpec("title", "title", "String", "VARCHAR(64)", "VARCHAR(64)",
                        "标题", true, true, true, "INPUT")
        );

        // 1. Malicious permissionPrefix blocked
        CodegenBlueprintDraft badPerm = new CodegenBlueprintDraft(
                "bad-perm", "demo", "com.bootfather.biz.demo", "DemoItem",
                "bf_biz_demo_item", "演示", "demo:item') || true //", "BootFather",
                validCols, objectMapper.writeValueAsString(validCols), "ACTIVE", "CRUD", 0L);
        assertThatThrownBy(() -> templateEngine.validateBlueprint(badPerm))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("permissionPrefix");

        // 2. AuditableEntity colliding field blocked
        List<CodegenColumnSpec> baseCollisionCols = List.of(
                new CodegenColumnSpec("tenant_id", "tenantId", "Long", "BIGINT", "BIGINT",
                        "租户", true, false, true, "NUMBER")
        );
        CodegenBlueprintDraft baseColDraft = new CodegenBlueprintDraft(
                "base-col", "demo", "com.bootfather.biz.demo", "DemoItem",
                "bf_biz_demo_item", "演示", "demo:item", "BootFather",
                baseCollisionCols, objectMapper.writeValueAsString(baseCollisionCols), "ACTIVE", "CRUD", 0L);
        assertThatThrownBy(() -> templateEngine.validateBlueprint(baseColDraft))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("基类审计字段冲突");

        // 3. businessTitle with '/' produces POI-safe excelSheetName
        CodegenBlueprintDraft slashTitle = new CodegenBlueprintDraft(
                "slash-title", "demo", "com.bootfather.biz.demo", "AssetItem",
                "bf_biz_asset_item", "IT/办公资产[2026]*", "demo:asset", "BootFather",
                validCols, objectMapper.writeValueAsString(validCols), "ACTIVE", "CRUD", 0L);
        List<GeneratedCodeFile> rendered = templateEngine.renderAll(slashTitle);
        String serviceSrc = findFileByExt(rendered, "Service.java").content();
        assertThat(serviceSrc).contains(".sheet(\"IT_办公资产_2026__\")");
    }

    private void compileGeneratedJava(List<GeneratedCodeFile> files, Path workDir) throws Exception {
        List<Path> javaSources = new ArrayList<>();
        for (GeneratedCodeFile file : files) {
            if ("java".equals(file.language())) {
                Path target = workDir.resolve(file.path());
                Files.createDirectories(target.getParent());
                Files.writeString(target, file.content(), StandardCharsets.UTF_8);
                javaSources.add(target);
            }
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).isNotNull();
        Path classesDir = workDir.resolve("classes");
        Files.createDirectories(classesDir);
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(
                diagnostics, null, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fileManager.getJavaFileObjectsFromPaths(javaSources);
            List<String> options = List.of(
                    "-classpath", System.getProperty("java.class.path"),
                    "-d", classesDir.toString(),
                    "--release", "21",
                    "-proc:none"
            );
            Boolean ok = compiler.getTask(null, fileManager, diagnostics, options, null, units).call();
            List<Diagnostic<? extends JavaFileObject>> errors = diagnostics.getDiagnostics().stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .toList();
            assertThat(errors).as("Generated Java must compile with 0 errors: %s", errors).isEmpty();
            assertThat(ok).isTrue();
        }
    }

    private GeneratedCodeFile findFileByExt(List<GeneratedCodeFile> files, String suffix) {
        return files.stream()
                .filter(f -> f.fileName().endsWith(suffix))
                .findFirst()
                .orElseThrow();
    }

    private void assertValidationFailed(FormSchemaDsl dsl, Map<String, Object> payload, String expectedHint) {
        assertThatThrownBy(() -> validator.validateSubmission(dsl, payload))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> {
                    BootFatherException bfe = (BootFatherException) ex;
                    assertThat(bfe.getErrorCode()).isEqualTo(StandardErrorCode.VALIDATION_FAILED);
                    assertThat(bfe.getMessage()).contains(expectedHint);
                });
    }
}
