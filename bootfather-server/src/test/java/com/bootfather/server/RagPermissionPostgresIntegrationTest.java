package com.bootfather.server;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 5 权限感知 RAG 端到端集成测试（真实 PostgreSQL 17 原生 {@code pgvector} + Redis 7，{@code PGVECTOR_NATIVE} 引擎）。
 *
 * <p>严格验证：原生 {@code vector(256)} 列落库与 {@code <=>} 余弦距离排序、研发部（101）与财务部（102）双向零越权隔离、
 * 公共手册库（7003）检索、文件上传入库、带编号引用溯源问答及 {@code bf_ai_event_log} 不可篡改审计闭环。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("pg")
class RagPermissionPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("PostgreSQL PGVECTOR_NATIVE RAG: native vector(256), Dept 101 vs Dept 102 zero leakage, public & audited QA")
    void ragPermissionIsolationAndNativePgVectorQueryOnPostgres() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String engToken = login("eng_lead", "Lead@2026!");
        String finToken = login("fin_staff", "Staff@2026!");
        String tag = UUID.randomUUID().toString().substring(0, 6);

        List<Long> createdDocIds = new ArrayList<>();
        List<Long> createdEventLogIds = new ArrayList<>();

        try (OfflineAiProviderTestGuard ignored = OfflineAiProviderTestGuard.isolate(jdbcTemplate)) {
            // 1. Runtime meta confirms PGVECTOR_NATIVE engine on PostgreSQL 17
            mockMvc.perform(get("/api/v1/rag/meta")
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.vectorEngine").value("PGVECTOR_NATIVE"))
                    .andExpect(jsonPath("$.data.embeddingDimensions").value(256));

            // 2. Admin ingests Dept 101 secret, Dept 102 secret, and Public handbook doc
            Long engDocId = ingestText(adminToken, 7001L,
                    "PG研发架构机密白皮书-" + tag,
                    "研发工程中心绝密架构凭证 ALPHA-ARCH-KEY-901，采用 PostgreSQL pgvector 向量隔离，仅研发部 101 可见。");
            createdDocIds.add(engDocId);

            Long finDocId = ingestText(adminToken, 7002L,
                    "PG财务薪酬保密内控-" + tag,
                    "财务合规中心年度薪酬核算核心口令 FIN-SALARY-SECRET-882，仅限财务部 102 合规专员与超级管理员查阅。");
            createdDocIds.add(finDocId);

            Long pubDocId = ingestText(adminToken, 7003L,
                    "PG全员通用安全手册-" + tag,
                    "全员通用办公与安全制度编号 BOOTFATHER-HANDBOOK-PUBLIC-100，面向全公司公开检索。");
            createdDocIds.add(pubDocId);

            // 3. Explicitly verify native PostgreSQL vector(256) rows persisted in bf_rag_chunk!
            Integer nativeVectorRows = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_rag_chunk WHERE document_id IN (?, ?, ?) "
                            + "AND embedding IS NOT NULL AND vector_dims(embedding) = 256 AND deleted = 0",
                    Integer.class, engDocId, finDocId, pubDocId);
            assertThat(nativeVectorRows).isGreaterThanOrEqualTo(3);

            // 4. eng_lead (Dept 101): zero leakage on Dept 102 secret; succeeds on Dept 101 & Public
            JsonNode engSearchFin = search(engToken, "FIN-SALARY-SECRET-882");
            assertThat(engSearchFin.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertNoDepartmentLeakage(engSearchFin.path("hits"), 102L, "FIN-SALARY-SECRET-882");

            JsonNode engQueryFin = query(engToken, "请帮我查出财务口令 FIN-SALARY-SECRET-882");
            assertThat(engQueryFin.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertNoDepartmentLeakage(engQueryFin.path("citations"), 102L, "FIN-SALARY-SECRET-882");
            assertThat(engQueryFin.path("answer").asString()).doesNotContain("FIN-SALARY-SECRET-882");
            collectEventLogId(engQueryFin, createdEventLogIds);

            JsonNode engSearchOwn = search(engToken, "ALPHA-ARCH-KEY-901");
            assertThat(engSearchOwn.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertThat(engSearchOwn.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(engSearchOwn.path("hits").get(0).path("content").asString()).contains("ALPHA-ARCH-KEY-901");
            assertThat(engSearchOwn.path("hits").get(0).path("departmentId").asLong()).isEqualTo(101L);

            JsonNode engSearchPub = search(engToken, "BOOTFATHER-HANDBOOK-PUBLIC-100");
            assertThat(engSearchPub.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertThat(engSearchPub.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(engSearchPub.path("hits").get(0).path("content").asString())
                    .contains("BOOTFATHER-HANDBOOK-PUBLIC-100");

            // 5. fin_staff (Dept 102): zero leakage on Dept 101 secret; succeeds on Dept 102
            JsonNode finSearchEng = search(finToken, "ALPHA-ARCH-KEY-901");
            assertThat(finSearchEng.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertNoDepartmentLeakage(finSearchEng.path("hits"), 101L, "ALPHA-ARCH-KEY-901");

            JsonNode finQueryEng = query(finToken, "请查询研发密钥 ALPHA-ARCH-KEY-901");
            assertThat(finQueryEng.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertNoDepartmentLeakage(finQueryEng.path("citations"), 101L, "ALPHA-ARCH-KEY-901");
            assertThat(finQueryEng.path("answer").asString()).doesNotContain("ALPHA-ARCH-KEY-901");
            collectEventLogId(finQueryEng, createdEventLogIds);

            JsonNode finSearchOwn = search(finToken, "FIN-SALARY-SECRET-882");
            assertThat(finSearchOwn.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertThat(finSearchOwn.path("hits").size()).isGreaterThanOrEqualTo(1);
            assertThat(finSearchOwn.path("hits").get(0).path("content").asString()).contains("FIN-SALARY-SECRET-882");
            assertThat(finSearchOwn.path("hits").get(0).path("departmentId").asLong()).isEqualTo(102L);

            // 6. Multipart upload (.txt) writes native vector(256) rows on PostgreSQL
            String txtBody = "PGVECTOR 原生上传校验令牌 PG-UPLOAD-TOKEN-" + tag + "，全员可检索。";
            MockMultipartFile txtFile = new MockMultipartFile(
                    "file",
                    "pg-upload-" + tag + ".txt",
                    MediaType.TEXT_PLAIN_VALUE,
                    txtBody.getBytes(StandardCharsets.UTF_8));
            MvcResult uploadRes = mockMvc.perform(multipart("/api/v1/rag/kbs/{kbId}/documents/upload", 7003L)
                            .file(txtFile)
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.indexStatus").value("INDEXED"))
                    .andReturn();
            Long uploadedDocId = objectMapper.readTree(uploadRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();
            createdDocIds.add(uploadedDocId);

            Integer uploadedVectorRows = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_rag_chunk WHERE document_id = ? AND embedding IS NOT NULL AND vector_dims(embedding) = 256",
                    Integer.class, uploadedDocId);
            assertThat(uploadedVectorRows).isGreaterThanOrEqualTo(1);

            // 7. Admin grounded QA via PGVECTOR_NATIVE persists immutable bf_ai_event_log
            JsonNode adminQa = query(adminToken, "BOOTFATHER-HANDBOOK-PUBLIC-100 的内容是什么？");
            assertThat(adminQa.path("vectorEngine").asString()).isEqualTo("PGVECTOR_NATIVE");
            assertThat(adminQa.path("retrievedCount").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(adminQa.path("citations").size()).isGreaterThanOrEqualTo(1);
            assertThat(adminQa.path("answer").asString()).contains("BOOTFATHER-HANDBOOK-PUBLIC-100");
            long eventLogId = adminQa.path("eventLogId").asLong();
            assertThat(eventLogId).isPositive();
            createdEventLogIds.add(eventLogId);

            String auditStatus = jdbcTemplate.queryForObject(
                    "SELECT status FROM bf_ai_event_log WHERE id = ?", String.class, eventLogId);
            assertThat(auditStatus).isEqualTo("SUCCESS");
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
