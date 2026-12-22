package com.bootfather.server;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 7 轻量化 JSON Schema 动态表单引擎 + 双模代码生成器 MySQL 8 端到端集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class LowCodeAndCodegenIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Stage 7 E2E (MySQL 8): AI form generation, strict submission validation B0101, DB introspection, preview & ZIP download")
    void lowcodeFormAndCodegenFullLifecycle() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String staffToken = login("fin_staff", "Staff@2026!");
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        Long createdFormId = null;
        Long createdSubmissionId = null;
        Long createdBlueprintId = null;

        try (OfflineAiProviderTestGuard ignored = OfflineAiProviderTestGuard.isolate(jdbcTemplate)) {
            // =========================================================================
            // Mode A: Dynamic Form Engine (AI NL generate -> create -> submit -> B0101)
            // =========================================================================

            // 1. Verify seeded form 9001 exists and is readable by normal employee (fin_staff)
            mockMvc.perform(get("/api/v1/lowcode/forms/9001")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.formCode").value("asset-requisition"))
                    .andExpect(jsonPath("$.data.fields.length()").value(10));

            // 2. Natural-language Chinese requirement -> FormSchemaDsl via POST /api/v1/lowcode/forms/ai-generate
            MvcResult aiFormRes = mockMvc.perform(post("/api/v1/lowcode/forms/ai-generate")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "requirement",
                                    "设计一个差旅费用报销申请表，包含报销人姓名、报销金额(1-20000)、所属部门(研发工程中心/财务合规中心/产品运营中心)、联系电话、联系邮箱、发生日期、是否加急和备注说明"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.formCode").isNotEmpty())
                    .andExpect(jsonPath("$.data.fields.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(7)))
                    .andReturn();

            JsonNode generatedDsl = objectMapper.readTree(aiFormRes.getResponse().getContentAsString()).path("data");
            String uniqueFormCode = "travel-exp-" + suffix;

            Map<String, Object> createFormBody = new LinkedHashMap<>();
            createFormBody.put("formCode", uniqueFormCode);
            createFormBody.put("formName", generatedDsl.path("formName").asString());
            createFormBody.put("description", generatedDsl.path("description").asString());
            createFormBody.put("schemaJson", objectMapper.writeValueAsString(generatedDsl));
            createFormBody.put("status", "ACTIVE");

            MvcResult createdFormRes = mockMvc.perform(post("/api/v1/lowcode/forms")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(createFormBody)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.formCode").value(uniqueFormCode))
                    .andExpect(jsonPath("$.data.submissionCount").value(0))
                    .andReturn();
            createdFormId = readDataId(createdFormRes);

            // Build valid submission data from generated DSL fields
            Map<String, Object> validPayload = new LinkedHashMap<>();
            String numberFieldKey = null;
            String phoneFieldKey = null;
            for (JsonNode field : generatedDsl.path("fields")) {
                String key = field.path("fieldKey").asString();
                String type = field.path("fieldType").asString();
                switch (type) {
                    case "TEXT" -> validPayload.put(key, "李明测试");
                    case "TEXTAREA" -> validPayload.put(key, "杭州客户现场支持差旅费");
                    case "NUMBER" -> {
                        validPayload.put(key, 1280);
                        numberFieldKey = key;
                    }
                    case "SELECT" -> validPayload.put(key, field.path("options").get(0).asString());
                    case "PHONE" -> {
                        validPayload.put(key, "13900139000");
                        phoneFieldKey = key;
                    }
                    case "EMAIL" -> validPayload.put(key, "liming@bootfather.com");
                    case "DATE" -> validPayload.put(key, "2026-12-03");
                    case "SWITCH" -> validPayload.put(key, false);
                    default -> validPayload.put(key, "sample");
                }
            }
            assertThat(numberFieldKey).isNotNull();
            assertThat(phoneFieldKey).isNotNull();

            // 3. Submit valid form data using normal employee (fin_staff) -> HTTP 200
            MvcResult submitRes = mockMvc.perform(post("/api/v1/lowcode/forms/{id}/submissions", createdFormId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("data", validPayload))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.formId").value(createdFormId))
                    .andExpect(jsonPath("$.data.formCode").value(uniqueFormCode))
                    .andReturn();
            createdSubmissionId = readDataId(submitRes);

            // 4. Submit invalid data (out-of-range number + bad phone) -> HTTP 400 B0101
            Map<String, Object> invalidPayload = new LinkedHashMap<>(validPayload);
            invalidPayload.put(numberFieldKey, 999999);
            invalidPayload.put(phoneFieldKey, "invalid-phone");

            mockMvc.perform(post("/api/v1/lowcode/forms/{id}/submissions", createdFormId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("data", invalidPayload))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("B0101"));

            // 5. Query submissions and verify count incremented to 1
            mockMvc.perform(get("/api/v1/lowcode/forms/{id}/submissions", createdFormId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .param("page", "1")
                            .param("pageSize", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.items[0].id").value(createdSubmissionId));

            mockMvc.perform(get("/api/v1/lowcode/forms/{id}", createdFormId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.submissionCount").value(1));

            // =========================================================================
            // Mode B: Dual-DB Introspection + AI Draft + Preview (9 files) + ZIP Stream
            // =========================================================================

            // 6. Introspect live MySQL 8 tables & bf_infra_param columns
            MvcResult tablesRes = mockMvc.perform(get("/api/v1/codegen/tables")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andReturn();
            List<String> tableNames = new ArrayList<>();
            objectMapper.readTree(tablesRes.getResponse().getContentAsString()).path("data")
                    .forEach(n -> tableNames.add(n.path("tableName").asString().toLowerCase()));
            assertThat(tableNames).contains("bf_infra_param", "bf_lc_form_schema", "bf_codegen_blueprint");

            MvcResult colsRes = mockMvc.perform(get("/api/v1/codegen/tables/bf_infra_param/columns")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andReturn();
            List<String> paramCols = new ArrayList<>();
            objectMapper.readTree(colsRes.getResponse().getContentAsString()).path("data")
                    .forEach(n -> paramCols.add(n.path("columnName").asString()));
            assertThat(paramCols)
                    .contains("param_key", "param_name", "param_value", "category")
                    .doesNotContain("id", "tenant_id", "created_at", "deleted", "version");

            // 7. AI-draft a blueprint -> save -> preview 9 files -> download & inspect ZIP
            MvcResult draftRes = mockMvc.perform(post("/api/v1/codegen/blueprints/ai-draft")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "requirement",
                                    "创建一个项目里程碑管理模块，包含里程碑名称、项目编号、负责人、预算金额、目标日期、状态(规划中/进行中/已完成)、是否关键节点和备注",
                                    "moduleName", "project",
                                    "packageName", "com.bootfather.biz.project"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.entityName").value("ProjectMilestone"))
                    .andExpect(jsonPath("$.data.packageName").value("com.bootfather.biz.project"))
                    .andReturn();

            JsonNode draftNode = objectMapper.readTree(draftRes.getResponse().getContentAsString()).path("data");
            String uniqueBpCode = "milestone-bp-" + suffix;

            Map<String, Object> createBpBody = new LinkedHashMap<>();
            createBpBody.put("blueprintCode", uniqueBpCode);
            createBpBody.put("moduleName", draftNode.path("moduleName").asString());
            createBpBody.put("packageName", draftNode.path("packageName").asString());
            createBpBody.put("entityName", draftNode.path("entityName").asString());
            createBpBody.put("tableName", draftNode.path("tableName").asString());
            createBpBody.put("businessTitle", draftNode.path("businessTitle").asString());
            createBpBody.put("permissionPrefix", draftNode.path("permissionPrefix").asString());
            createBpBody.put("author", draftNode.path("author").asString());
            createBpBody.put("columnsJson", draftNode.path("columnsJson").asString());
            createBpBody.put("status", "ACTIVE");

            MvcResult createdBpRes = mockMvc.perform(post("/api/v1/codegen/blueprints")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(createBpBody)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.blueprintCode").value(uniqueBpCode))
                    .andReturn();
            createdBlueprintId = readDataId(createdBpRes);

            // Preview -> assert all 9 generated files
            MvcResult previewRes = mockMvc.perform(get("/api/v1/codegen/blueprints/{id}/preview", createdBlueprintId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.length()").value(9))
                    .andReturn();

            List<String> previewPaths = new ArrayList<>();
            objectMapper.readTree(previewRes.getResponse().getContentAsString()).path("data")
                    .forEach(n -> previewPaths.add(n.path("path").asString()));
            assertThat(previewPaths).hasSize(9);

            // Download ZIP -> open with ZipInputStream and assert all 9 files exist and are non-empty
            MvcResult zipRes = mockMvc.perform(get("/api/v1/codegen/blueprints/{id}/download", createdBlueprintId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, org.hamcrest.Matchers.containsString("application/zip")))
                    .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                            org.hamcrest.Matchers.containsString("ProjectMilestone-codegen.zip")))
                    .andReturn();

            byte[] zipBytes = zipRes.getResponse().getContentAsByteArray();
            assertThat(zipBytes).isNotEmpty();

            List<String> zipEntries = new ArrayList<>();
            try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    byte[] content = zis.readAllBytes();
                    assertThat(content).as("ZIP entry %s must not be empty", entry.getName()).isNotEmpty();
                    zipEntries.add(entry.getName());
                }
            }
            assertThat(zipEntries).containsExactlyInAnyOrderElementsOf(previewPaths);

            // Verify seeded blueprint 9101 also previews 9 files cleanly
            mockMvc.perform(get("/api/v1/codegen/blueprints/9101/preview")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(9));

            // Clean delete via REST endpoints
            mockMvc.perform(delete("/api/v1/lowcode/forms/submissions/{subId}", createdSubmissionId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk());
            mockMvc.perform(delete("/api/v1/lowcode/forms/{id}", createdFormId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk());
            mockMvc.perform(delete("/api/v1/codegen/blueprints/{id}", createdBlueprintId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk());
        } finally {
            if (createdSubmissionId != null) {
                jdbcTemplate.update("DELETE FROM bf_lc_form_submission WHERE id = ?", createdSubmissionId);
            }
            if (createdFormId != null) {
                jdbcTemplate.update("DELETE FROM bf_lc_form_schema WHERE id = ?", createdFormId);
            }
            if (createdBlueprintId != null) {
                jdbcTemplate.update("DELETE FROM bf_codegen_blueprint WHERE id = ?", createdBlueprintId);
            }
        }
    }

    private Long readDataId(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("id").asLong();
    }

    private String login(String username, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username,
                                "password", password,
                                "deviceType", "WEB"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString())
                .path("data").path("accessToken").asString();
    }
}
