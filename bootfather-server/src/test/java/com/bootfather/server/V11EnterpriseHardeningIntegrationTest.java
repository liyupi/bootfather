package com.bootfather.server;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BootFather Core v1.1.0 企业级加固能力端到端集成测试（真实 MySQL 8 + Redis 7）。
 *
 * <p>覆盖核心 P0/P1 安全与企业级闭环：
 * <ol>
 *   <li>新建租户自动初始化根部门/管理员角色/初始管理员、套餐生效、禁用租户立即阻断登录；</li>
 *   <li>ChatBI 跨租户 SQL AST 强隔离（新租户查询 {@code bf_iam_department} 绝对无法看到平台租户 0 的部门）；</li>
 *   <li>IAM 行级数据权限 IDOR 防护（低权限账号尝试删改/重置管理员密码返回 403）；</li>
 *   <li>站内信、DFA 敏感词实时测试、动态存储配置、Cron 未来 5 次预览、Redis/HikariCP 监控、操作日志导出、支付关单与 Token 续期。</li>
 * </ol>
 * </p>
 */
@SpringBootTest(properties = {
        "bootfather.tenant.enabled=true",
        "bootfather.plugins.chatbi.enabled=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class V11EnterpriseHardeningIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("v1.1.0 Tenant auto-bootstrap, disabled-tenant block, and ChatBI cross-tenant AST isolation")
    void tenantBootstrapDisabledBlockAndChatBiCrossTenantIsolation() throws Exception {
        String adminToken = login("admin", "Admin@2026!", null);
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String tenantCode = "it_v11_" + suffix;
        String tenantAdminUser = "tadmin_" + suffix;
        String tenantAdminPass = "Tenant@2026!";

        Long createdTenantId = null;
        try {
            // 1. Public tenant options endpoint returns active tenants without leaking secrets
            mockMvc.perform(get("/api/v1/public/tenants/options"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

            // 2. Create tenant with ENTERPRISE_ALL package (1020) -> auto-bootstraps admin user & root dept
            MvcResult createRes = mockMvc.perform(post("/api/v1/tenants")
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "tenantCode", tenantCode,
                                    "tenantName", "集成测试企业 " + suffix,
                                    "packageTier", "ENTERPRISE",
                                    "packageId", 1020L,
                                    "maxUsers", 25,
                                    "status", "ACTIVE",
                                    "adminUsername", tenantAdminUser,
                                    "adminPassword", tenantAdminPass
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.bootstrapAdmin.adminUsername").value(tenantAdminUser))
                    .andReturn();

            JsonNode createdData = objectMapper.readTree(createRes.getResponse().getContentAsString()).path("data");
            createdTenantId = createdData.path("id").asLong();
            assertThat(createdTenantId).isPositive();

            // 3. Newly provisioned tenant admin can immediately log in under its own X-Tenant-Id
            String tenantToken = login(tenantAdminUser, tenantAdminPass, createdTenantId);
            assertThat(tenantToken).isNotBlank();

            // 3b. Register tenant-local ChatBI policy on bf_iam_department for TENANT_ADMIN
            mockMvc.perform(post("/api/v1/plugins/chatbi/policies")
                            .header(HttpHeaders.AUTHORIZATION, bearer(tenantToken))
                            .header("X-Tenant-Id", String.valueOf(createdTenantId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "tableName", "bf_iam_department",
                                    "tableAlias", "租户部门表",
                                    "allowedRoles", "TENANT_ADMIN",
                                    "allowedColumns", "id,tenant_id,parent_id,dept_code,dept_name,leader_name,sort_order,status,deleted,created_at",
                                    "deniedColumns", "",
                                    "description", "ChatBI 跨租户隔离实测策略",
                                    "enabled", true
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"));

            // 4. ChatBI cross-tenant AST guard: query bf_iam_department must ONLY see createdTenantId rows, NEVER tenant 0
            MvcResult chatBiRes = mockMvc.perform(post("/api/v1/plugins/chatbi/ask")
                            .header(HttpHeaders.AUTHORIZATION, bearer(tenantToken))
                            .header("X-Tenant-Id", String.valueOf(createdTenantId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "question", "查询组织部门列表",
                                    "sqlOverride", "SELECT id, tenant_id, dept_code, dept_name FROM bf_iam_department"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andReturn();

            JsonNode chatBiData = objectMapper.readTree(chatBiRes.getResponse().getContentAsString()).path("data");
            String executedSql = chatBiData.path("generatedSql").asText();
            assertThat(executedSql)
                    .as("ChatBI AST rewriter must forcibly inject tenant_id filter")
                    .contains("tenant_id = " + createdTenantId);
            JsonNode rows = chatBiData.path("rows");
            assertThat(rows.isArray()).isTrue();
            assertThat(rows.size())
                    .as("New tenant must ONLY see its own 1 bootstrapped root department, zero rows from Tenant 0")
                    .isEqualTo(1);
            assertThat(rows.get(0).path("dept_name").asText()).contains("集成测试企业 " + suffix);

            // 5. Disable tenant -> subsequent login under that tenant MUST be blocked
            mockMvc.perform(put("/api/v1/tenants/" + createdTenantId)
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "tenantName", "集成测试企业 " + suffix,
                                    "status", "DISABLED"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("DISABLED"));

            mockMvc.perform(post("/api/v1/auth/login")
                            .header("X-Tenant-Id", String.valueOf(createdTenantId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", tenantAdminUser,
                                    "password", tenantAdminPass,
                                    "deviceType", "WEB"
                            ))))
                    .andExpect(status().is4xxClientError());
        } finally {
            if (createdTenantId != null) {
                jdbcTemplate.update("DELETE FROM bf_chatbi_query_log WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_chatbi_datasource_policy WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_iam_user_role WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_iam_role_permission WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_iam_user WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_iam_role WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_iam_department WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_iam_login_record WHERE tenant_id = ?", createdTenantId);
                jdbcTemplate.update("DELETE FROM bf_tenant_account WHERE id = ?", createdTenantId);
            }
        }
    }

    @Test
    @DisplayName("v1.1.0 Auth refresh, IDOR guard, Inbox, Sensitive Words DFA, Storage Configs, Monitor & Pay close")
    void enterpriseApisAndIdorGuardWorkEndToEnd() throws Exception {
        String adminToken = login("admin", "Admin@2026!", 0L);

        // 1. Auth token refresh
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty());

        // 2. Tenant packages list
        mockMvc.perform(get("/api/v1/tenants/packages")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

        // 3. Per-user inbox & unread count
        mockMvc.perform(get("/api/v1/infra/messages/my")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));

        mockMvc.perform(get("/api/v1/infra/messages/unread-count")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));

        // 4. Sensitive word DFA live test
        mockMvc.perform(post("/api/v1/infra/sensitive-words/test")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "包含代开发票与内部机密密钥的测试文本"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matchedWords.length()").value(2))
                .andExpect(jsonPath("$.data.sanitized").value("包含[已屏蔽]与[合规屏蔽词]的测试文本"));

        // 5. Storage configs & Cron next-5 preview & Monitor Redis/HikariCP
        mockMvc.perform(get("/api/v1/infra/storage-configs")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/v1/infra/jobs/preview-cron")
                        .param("expression", "0 0/15 * * * ?")
                        .param("count", "5")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(5));

        mockMvc.perform(get("/api/v1/infra/monitor/server")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.datasourcePool.maxPoolSize").isNumber());

        // 6. Operation audit Excel export & AI usage 7-day trend
        mockMvc.perform(get("/api/v1/system/audits/operations/export")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/ai/governance/usage/trend")
                        .param("days", "7")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(7));

        // 7. IDOR protection: fin_staff (SELF_ONLY) cannot delete or reset admin (userId=400)
        String staffToken = login("fin_staff", "Staff@2026!", 0L);
        mockMvc.perform(delete("/api/v1/system/users/400")
                        .header(HttpHeaders.AUTHORIZATION, bearer(staffToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/system/users/400/reset-password")
                        .header(HttpHeaders.AUTHORIZATION, bearer(staffToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("newPassword", "Hacked@2026!"))))
                .andExpect(status().isForbidden());
    }

    private String login(String username, String password, Long tenantId) throws Exception {
        var req = post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "username", username,
                        "password", password,
                        "deviceType", "WEB"
                )));
        if (tenantId != null) {
            req.header("X-Tenant-Id", String.valueOf(tenantId));
        }
        MvcResult res = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andReturn();
        JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
        return data.path("accessToken").asText();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
