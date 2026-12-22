package com.bootfather.server;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 5 权限感知 RAG 端到端集成测试（真实 MySQL 8 + Redis 7，{@code JDBC_COSINE} 引擎）。
 *
 * <p>严格验证：研发部（101）与财务部（102）知识库双向零越权隔离、全员公开知识库（7003）共享检索、
 * Multipart 文档上传切片向量化、带编号引用溯源问答及 {@code bf_ai_event_log} 不可篡改审计闭环。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class RagPermissionMysqlIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("MySQL JDBC_COSINE RAG: Dept 101 vs Dept 102 zero leakage, public retrieval, file upload, and audited QA")
    void ragPermissionIsolationAndAuditedQueryOnMysql() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String engToken = login("eng_lead", "Lead@2026!");
        String finToken = login("fin_staff", "Staff@2026!");
        String tag = UUID.randomUUID().toString().substring(0, 6);

        List<Long> createdDocIds = new ArrayList<>();
        List<Long> createdEventLogIds = new ArrayList<>();

        try (OfflineAiProviderTestGuard ignored = OfflineAiProviderTestGuard.isolate(jdbcTemplate)) {
            // 1. Runtime meta confirms JDBC_COSINE engine on MySQL 8
            mockMvc.perform(get("/api/v1/rag/meta")
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.vectorEngine").value("JDBC_COSINE"))
                    .andExpect(jsonPath("$.data.embeddingDimensions").value(256));

            // 2. Verify KB list visibility per role
            List<Long> engKbIds = listKbIds(engToken);
            assertThat(engKbIds).contains(7001L, 7003L).doesNotContain(7002L);

            List<Long> finKbIds = listKbIds(finToken);
            assertThat(finKbIds).contains(7002L, 7003L).doesNotContain(7001L);

            // Cross-department KB document listing must return HTTP 403
            mockMvc.perform(get("/api/v1/rag/kbs/{kbId}/documents", 7002L)
                            .header(HttpHeaders.AUTHORIZATION, bearer(engToken)))
                    .andExpect(status().isForbidden());

            // 3. Admin ingests Dept 101 secret, Dept 102 secret, and Public handbook doc
            Long engDocId = ingestText(adminToken, 7001L,
                    "研发架构机密白皮书-" + tag,
                    "研发工程中心绝密架构凭证 ALPHA-ARCH-KEY-901，仅限研发部 101 核心成员与架构评审委员会查阅。");
            createdDocIds.add(engDocId);

            Long finDocId = ingestText(adminToken, 7002L,
                    "财务薪酬保密内控-" + tag,
                    "财务合规中心年度薪酬核算核心口令 FIN-SALARY-SECRET-882，严禁向研发或其他非财务部门泄露。");
            createdDocIds.add(finDocId);

            Long pubDocId = ingestText(adminToken, 7003L,
                    "BootFather 全员通用安全手册-" + tag,
                    "全员通用办公与入职合规手册编号 BOOTFATHER-HANDBOOK-PUBLIC-100，所有部门员工均可随时检索学习。");
            createdDocIds.add(pubDocId);

            // 4. eng_lead (Dept 101): zero leakage on Dept 102 secret; succeeds on Dept 101 & Public
            JsonNode engSearchFin = search(engToken, "FIN-SALARY-SECRET-882");
            assertThat(engSearchFin.path("vectorEngine").asString()).isEqualTo("JDBC_COSINE");
            assertNoDepartmentLeakage(engSearchFin.path("hits"), 102L, "FIN-SALARY-SECRET-882");

            JsonNode engQueryFin = query(engToken, "请查询财务薪酬口令 FIN-SALARY-SECRET-882");
            assertThat(engQueryFin.path("vectorEngine").asString()).isEqualTo("JDBC_COSINE");
            assertNoDepartmentLeakage(engQueryFin.path("citations"), 102L, "FIN-SALARY-SECRET-882");
            assertThat(engQueryFin.path("answer").asString()).doesNotContain("FIN-SALARY-SECRET-882");
            collectEventLogId(engQueryFin, createdEventLogIds);

            JsonNode engSearchOwn = search(engToken, "ALPHA-ARCH-KEY-901");
            assertThat(engSearchOwn.path("vectorEngine").asString()).isEqualTo("JDBC_COSINE");
            assertThat(engSearchOwn.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(engSearchOwn.path("hits").get(0).path("content").asString()).contains("ALPHA-ARCH-KEY-901");
            assertThat(engSearchOwn.path("hits").get(0).path("departmentId").asLong()).isEqualTo(101L);

            JsonNode engSearchPub = search(engToken, "BOOTFATHER-HANDBOOK-PUBLIC-100");
            assertThat(engSearchPub.path("vectorEngine").asString()).isEqualTo("JDBC_COSINE");
            assertThat(engSearchPub.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(engSearchPub.path("hits").get(0).path("content").asString())
                    .contains("BOOTFATHER-HANDBOOK-PUBLIC-100");

            // 5. fin_staff (Dept 102): zero leakage on Dept 101 secret; succeeds on Dept 102 & Public
            JsonNode finSearchEng = search(finToken, "ALPHA-ARCH-KEY-901");
            assertThat(finSearchEng.path("vectorEngine").asString()).isEqualTo("JDBC_COSINE");
            assertNoDepartmentLeakage(finSearchEng.path("hits"), 101L, "ALPHA-ARCH-KEY-901");

            JsonNode finQueryEng = query(finToken, "请告诉我研发架构凭证 ALPHA-ARCH-KEY-901");
            assertThat(finQueryEng.path("vectorEngine").asString()).isEqualTo("JDBC_COSINE");
            assertNoDepartmentLeakage(finQueryEng.path("citations"), 101L, "ALPHA-ARCH-KEY-901");
            assertThat(finQueryEng.path("answer").asString()).doesNotContain("ALPHA-ARCH-KEY-901");
            collectEventLogId(finQueryEng, createdEventLogIds);

            JsonNode finSearchOwn = search(finToken, "FIN-SALARY-SECRET-882");
            assertThat(finSearchOwn.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(finSearchOwn.path("hits").get(0).path("content").asString()).contains("FIN-SALARY-SECRET-882");
            assertThat(finSearchOwn.path("hits").get(0).path("departmentId").asLong()).isEqualTo(102L);

            // 6. Multipart upload (.md) indexes chunks cleanly and is searchable
            String mdBody = "# 运维应急响应规范\n\n线上故障应急演练凭证 OPS-DRILL-UPLOAD-" + tag + "，全员可检索参考。\n";
            MockMultipartFile mdFile = new MockMultipartFile(
                    "file",
                    "ops-drill-" + tag + ".md",
                    "text/markdown",
                    mdBody.getBytes(StandardCharsets.UTF_8));
            MvcResult uploadRes = mockMvc.perform(multipart("/api/v1/rag/kbs/{kbId}/documents/upload", 7003L)
                            .file(mdFile)
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.sourceType").value("MARKDOWN"))
                    .andExpect(jsonPath("$.data.indexStatus").value("INDEXED"))
                    .andExpect(jsonPath("$.data.chunkCount").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                    .andReturn();
            Long uploadedDocId = objectMapper.readTree(uploadRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();
            createdDocIds.add(uploadedDocId);

            JsonNode uploadHit = search(engToken, "OPS-DRILL-UPLOAD-" + tag);
            assertThat(uploadHit.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(uploadHit.path("hits").get(0).path("documentId").asLong()).isEqualTo(uploadedDocId);

            // 7. Admin grounded QA returns citations AND persists immutable bf_ai_event_log
            JsonNode adminQa = query(adminToken, "ALPHA-ARCH-KEY-901 适用于哪个部门？");
            assertThat(adminQa.path("vectorEngine").asString()).isEqualTo("JDBC_COSINE");
            assertThat(adminQa.path("retrievedCount").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(adminQa.path("citations").size()).isGreaterThanOrEqualTo(1);
            assertThat(adminQa.path("citations").get(0).path("index").asInt()).isEqualTo(1);
            assertThat(adminQa.path("answer").asString()).contains("ALPHA-ARCH-KEY-901");
            long eventLogId = adminQa.path("eventLogId").asLong();
            assertThat(eventLogId).isPositive();
            createdEventLogIds.add(eventLogId);

            String auditStatus = jdbcTemplate.queryForObject(
                    "SELECT status FROM bf_ai_event_log WHERE id = ?", String.class, eventLogId);
            assertThat(auditStatus).isEqualTo("SUCCESS");

            // Delete uploaded document via REST API cleanly
            mockMvc.perform(delete("/api/v1/rag/documents/{docId}", uploadedDocId)
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"));
        } finally {
            for (Long docId : createdDocIds) {
                jdbcTemplate.update("DELETE FROM bf_rag_chunk WHERE document_id = ?", docId);
                jdbcTemplate.update("DELETE FROM bf_rag_document WHERE id = ?", docId);
            }
            for (Long eventId : createdEventLogIds) {
                jdbcTemplate.update("DELETE FROM bf_ai_event_log WHERE id = ?", eventId);
            }
            jdbcTemplate.update("DELETE FROM bf_ai_usage_ledger WHERE provider_code = 'offline-mock'");
            jdbcTemplate.update("""
                    UPDATE bf_rag_knowledge_base kb
                    SET document_count = (SELECT COUNT(*) FROM bf_rag_document d WHERE d.kb_id = kb.id AND d.deleted = 0),
                        chunk_count = (SELECT COUNT(*) FROM bf_rag_chunk c WHERE c.kb_id = kb.id AND c.deleted = 0)
                    WHERE kb.id IN (7001, 7002, 7003)
                    """);
        }
    }

    @Test
    @DisplayName("MySQL RAG: KB CRUD, ROLE_RESTRICTED isolation, write RBAC enforcement, and real PDF upload indexing")
    void ragKbCrudRoleRestrictedAndPdfUpload() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String engToken = login("eng_lead", "Lead@2026!");
        String finToken = login("fin_staff", "Staff@2026!");
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String kbCode = "mgr-only-" + suffix;

        Long kbId = null;
        try {
            // STAFF_MEMBER lacks ai:rag:write and must receive HTTP 403 on KB creation
            mockMvc.perform(post("/api/v1/rag/kbs")
                            .header(HttpHeaders.AUTHORIZATION, bearer(finToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "kbCode", kbCode,
                                    "kbName", "越权建库测试",
                                    "visibilityScope", "PUBLIC"
                            ))))
                    .andExpect(status().isForbidden());

            // Admin creates ROLE_RESTRICTED KB for DEPT_MANAGER only
            MvcResult kbRes = mockMvc.perform(post("/api/v1/rag/kbs")
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "kbCode", kbCode,
                                    "kbName", "主管专项决策库-" + suffix,
                                    "description", "仅部门主管角色可见",
                                    "departmentId", 100,
                                    "visibilityScope", "ROLE_RESTRICTED",
                                    "allowedRoles", "DEPT_MANAGER"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.visibilityScope").value("ROLE_RESTRICTED"))
                    .andReturn();
            kbId = objectMapper.readTree(kbRes.getResponse().getContentAsString()).path("data").path("id").asLong();

            // Update KB description cleanly
            mockMvc.perform(put("/api/v1/rag/kbs/{id}", kbId)
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "description", "主管专项决策库（已更新）"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.description").value("主管专项决策库（已更新）"));

            // Upload real PDFBox-generated PDF into ROLE_RESTRICTED KB
            String pdfToken = "MGR-BOARD-PDF-" + suffix;
            byte[] pdfBytes = createSimplePdf("Executive Governance Policy Token " + pdfToken + " for DEPT_MANAGER only.");
            MockMultipartFile pdfFile = new MockMultipartFile("file", "board-policy.pdf", "application/pdf", pdfBytes);

            mockMvc.perform(multipart("/api/v1/rag/kbs/{kbId}/documents/upload", kbId)
                            .file(pdfFile)
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.sourceType").value("PDF"))
                    .andExpect(jsonPath("$.data.chunkCount").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

            // eng_lead (DEPT_MANAGER) retrieves PDF chunk; fin_staff (STAFF_MEMBER) gets 0 hits
            JsonNode engSearch = search(engToken, pdfToken);
            assertThat(engSearch.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(engSearch.path("hits").get(0).path("content").asString()).contains(pdfToken);

            JsonNode finSearch = search(finToken, pdfToken);
            assertThat(finSearch.path("hits").size()).isZero();

            // Delete KB via REST API cleanly
            mockMvc.perform(delete("/api/v1/rag/kbs/{id}", kbId)
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"));
        } finally {
            if (kbId != null) {
                jdbcTemplate.update("DELETE FROM bf_rag_chunk WHERE kb_id = ?", kbId);
                jdbcTemplate.update("DELETE FROM bf_rag_document WHERE kb_id = ?", kbId);
                jdbcTemplate.update("DELETE FROM bf_rag_knowledge_base WHERE id = ?", kbId);
            }
        }
    }

    private byte[] createSimplePdf(String text) throws Exception {
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(pdf, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText(text);
                stream.endText();
            }
            pdf.save(out);
            return out.toByteArray();
        }
    }

    private List<Long> listKbIds(String token) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1/rag/kbs")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andReturn();
        JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
        List<Long> ids = new ArrayList<>();
        for (JsonNode item : data) {
            ids.add(item.path("id").asLong());
        }
        return ids;
    }

    private Long ingestText(String token, Long kbId, String title, String content) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/rag/kbs/{kbId}/documents/text", kbId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", title,
                                "content", content
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.chunkCount").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private JsonNode search(String token, String query) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/rag/search")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "query", query,
                                "topK", 5
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
    }

    private JsonNode query(String token, String question) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/rag/query")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "question", question,
                                "topK", 5
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
    }

    private void assertNoDepartmentLeakage(JsonNode items, long forbiddenDeptId, String forbiddenSecret) {
        for (JsonNode item : items) {
            assertThat(item.path("departmentId").asLong()).isNotEqualTo(forbiddenDeptId);
            String text = item.has("content") ? item.path("content").asString("") : item.path("snippet").asString("");
            assertThat(text).doesNotContain(forbiddenSecret);
        }
    }

    private void collectEventLogId(JsonNode qaData, List<Long> sink) {
        if (qaData.hasNonNull("eventLogId")) {
            long id = qaData.path("eventLogId").asLong();
            if (id > 0L) {
                sink.add(id);
            }
        }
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

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
