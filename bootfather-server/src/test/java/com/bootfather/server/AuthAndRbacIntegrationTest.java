package com.bootfather.server;

import java.net.URI;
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
 * Stage 2 认证鉴权、等保安全基线、RBAC、行级数据权限与在线会话踢出端到端集成测试（真实 MySQL 8 + Redis 7）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class AuthAndRbacIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("1. Anonymous access to protected IAM endpoint is rejected with HTTP 401 (A0100)")
    void anonymousAccessRejected() throws Exception {
        mockMvc.perform(get("/api/v1/system/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("A0100"));
    }

    @Test
    @DisplayName("2. URL path normalization bypass vectors (matrix param and encoded traversal) are rejected with HTTP 403")
    void urlPathBypassRejected() throws Exception {
        mockMvc.perform(get(URI.create("/api/v1/system/users;jsessionid=evil")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("A0101"));

        mockMvc.perform(get(URI.create("/api/v1/public/meta/..%2f../system/users")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("A0101"));
    }

    @Test
    @DisplayName("3 & 4. Admin login, profile, dynamic routes, full user CRUD, SM4 phone mask, and audit trail persistence")
    void adminLoginRoutesCrudAndAuditTrail() throws Exception {
        String adminToken = loginAndExtractToken("admin", "Admin@2026!");
        assertThat(adminToken).isNotBlank();

        // /auth/me
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.username").value("admin"))
                .andExpect(jsonPath("$.data.dataScope").value("ALL"));

        // /system/permissions/my-routes (V11 added 6th menu: /system/positions)
        mockMvc.perform(get("/api/v1/system/permissions/my-routes")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data[0].permCode").value("iam:system"))
                .andExpect(jsonPath("$.data[0].children.length()").value(6));

        // Verify public captcha endpoint (disabled by default in baseline profile)
        mockMvc.perform(get("/api/v1/auth/captcha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.enabled").value(false));

        // Verify V11 IAM positions and latest notices endpoints
        mockMvc.perform(get("/api/v1/system/positions")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(4)));

        mockMvc.perform(get("/api/v1/infra/notices/latest")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));

        // Verify roles, permission tree, and department tree read endpoints
        mockMvc.perform(get("/api/v1/system/roles")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

        mockMvc.perform(get("/api/v1/system/permissions/tree")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].permCode").value("iam:system"));

        mockMvc.perform(get("/api/v1/system/departments/tree")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].deptCode").value("HQ"));

        // Create temporary user
        String tempUsername = "it_temp_" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> createPayload = Map.of(
                "username", tempUsername,
                "password", "TempUser@2026!",
                "displayName", "集成测试临时成员",
                "email", tempUsername + "@bootfather.com",
                "phone", "13800138000",
                "departmentId", 101L,
                "status", "ACTIVE",
                "roleIds", List.of(202L)
        );
        MvcResult createResult = mockMvc.perform(post("/api/v1/system/users")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.username").value(tempUsername))
                .andExpect(jsonPath("$.data.phoneMasked").value("138****8000"))
                .andReturn();

        JsonNode createdData = objectMapper.readTree(createResult.getResponse().getContentAsString()).path("data");
        long tempUserId = createdData.path("id").asLong();
        assertThat(tempUserId).isPositive();

        // List users with keyword filter
        mockMvc.perform(get("/api/v1/system/users")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .param("page", "1")
                        .param("pageSize", "20")
                        .param("keyword", tempUsername))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].username").value(tempUsername));

        // Update user
        Map<String, Object> updatePayload = Map.of(
                "displayName", "集成测试已更新成员",
                "email", tempUsername + "@bootfather.com",
                "phone", "138****8000",
                "departmentId", 101L,
                "status", "ACTIVE",
                "roleIds", List.of(202L)
        );
        mockMvc.perform(put("/api/v1/system/users/{id}", tempUserId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updatePayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.displayName").value("集成测试已更新成员"))
                .andExpect(jsonPath("$.data.phoneMasked").value("138****8000"));

        // Delete user
        mockMvc.perform(delete("/api/v1/system/users/{id}", tempUserId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));

        // Verify operation audit logs persisted for CREATE_USER / UPDATE_USER / DELETE_USER
        MvcResult auditResult = mockMvc.perform(get("/api/v1/system/audits/operations")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .param("page", "1")
                        .param("pageSize", "30")
                        .param("keyword", "USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andReturn();

        JsonNode auditItems = objectMapper.readTree(auditResult.getResponse().getContentAsString())
                .path("data").path("items");
        List<String> matchedActions = new ArrayList<>();
        for (JsonNode item : auditItems) {
            if (item.path("detail").asString("").contains(tempUsername)) {
                matchedActions.add(item.path("action").asString());
            }
        }
        assertThat(matchedActions).contains("CREATE_USER", "UPDATE_USER", "DELETE_USER");

        // Verify login audit records endpoint
        mockMvc.perform(get("/api/v1/system/audits/logins")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .param("page", "1")
                        .param("pageSize", "10")
                        .param("keyword", "admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName("5. Privilege escalation blocked: fin_staff cannot create users (HTTP 403 A0101) but can fetch my-routes")
    void privilegeEscalationBlockedForStaff() throws Exception {
        String staffToken = loginAndExtractToken("fin_staff", "Staff@2026!");

        // /my-routes only requires login, no admin permission
        mockMvc.perform(get("/api/v1/system/permissions/my-routes")
                        .header(HttpHeaders.AUTHORIZATION, bearer(staffToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data[0].children.length()").value(1))
                .andExpect(jsonPath("$.data[0].children[0].permCode").value("iam:user:read"));

        // Attempting write operation without iam:user:write must return 403 A0101
        Map<String, Object> payload = Map.of(
                "username", "illegal_create_" + UUID.randomUUID().toString().substring(0, 6),
                "password", "TempUser@2026!",
                "displayName", "越权创建测试",
                "departmentId", 102L,
                "status", "ACTIVE",
                "roleIds", List.of(202L)
        );
        mockMvc.perform(post("/api/v1/system/users")
                        .header(HttpHeaders.AUTHORIZATION, bearer(staffToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("A0101"));
    }

    @Test
    @DisplayName("6. Row-level DataScope: eng_lead (Dept 101 DEPT_AND_CHILDREN) sees eng_lead and NOT fin_staff (Dept 102)")
    void rowLevelDataScopeEnforced() throws Exception {
        String leadToken = loginAndExtractToken("eng_lead", "Lead@2026!");

        MvcResult result = mockMvc.perform(get("/api/v1/system/users")
                        .header(HttpHeaders.AUTHORIZATION, bearer(leadToken))
                        .param("page", "1")
                        .param("pageSize", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andReturn();

        JsonNode items = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("items");
        List<String> visibleUsernames = new ArrayList<>();
        for (JsonNode item : items) {
            visibleUsernames.add(item.path("username").asString());
        }
        assertThat(visibleUsernames).contains("eng_lead");
        assertThat(visibleUsernames).doesNotContain("fin_staff");
        assertThat(visibleUsernames).doesNotContain("admin");
    }

    @Test
    @DisplayName("7. Brute-force lockout: 5 failed logins trigger HTTP 423 (A0102) on subsequent attempt")
    void bruteForceLockoutTriggered() throws Exception {
        String targetUsername = "brute_target_" + UUID.randomUUID().toString().substring(0, 8);
        String body = objectMapper.writeValueAsString(Map.of(
                "username", targetUsername,
                "password", "WrongPass@123",
                "deviceType", "WEB"
        ));

        for (int attempt = 1; attempt <= 5; attempt++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("A0103"));
        }

        // 6th attempt must be blocked with HTTP 423 Locked (A0102)
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("A0102"));
    }

    @Test
    @DisplayName("8. Online session kick: admin kicking user 402 immediately invalidates fin_staff token (HTTP 401)")
    void onlineSessionKickInvalidatesToken() throws Exception {
        String staffToken = loginAndExtractToken("fin_staff", "Staff@2026!");
        String adminToken = loginAndExtractToken("admin", "Admin@2026!");

        // Before kick: fin_staff token is valid
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, bearer(staffToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(402));

        // Admin views sessions and kicks user 402
        mockMvc.perform(get("/api/v1/auth/sessions")
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));

        mockMvc.perform(post("/api/v1/auth/sessions/{userId}/kick", 402L)
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));

        // After kick: fin_staff's previously issued token must now return HTTP 401 (A0100)
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, bearer(staffToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("A0100"));
    }

    private String loginAndExtractToken(String username, String password) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "username", username,
                "password", password,
                "deviceType", "WEB"
        ));
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("accessToken").asString();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
