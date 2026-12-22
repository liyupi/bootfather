package com.bootfather.server;

import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.infra.service.InfraParamService;
import com.bootfather.core.system.domain.IamRoleEntity;
import com.bootfather.core.system.domain.IamRolePermissionEntity;
import com.bootfather.core.system.domain.IamUserEntity;
import com.bootfather.core.system.domain.IamUserRoleEntity;
import com.bootfather.core.system.mapper.IamRoleMapper;
import com.bootfather.core.system.mapper.IamRolePermissionMapper;
import com.bootfather.core.system.mapper.IamUserMapper;
import com.bootfather.core.system.mapper.IamUserRoleMapper;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.core.tenant.persistence.TenantLineInterceptorCustomizer;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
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
 * Stage 3 多租户开启态（{@code bootfather.tenant.enabled=true}）端到端隔离与防伪造集成测试（真实 MySQL 8 + Redis 7）。
 */
@SpringBootTest(properties = "bootfather.tenant.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class TenantEnabledIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private InfraParamService paramService;

    @Autowired
    private ObjectProvider<TenantLineInterceptorCustomizer> tenantCustomizerProvider;

    @Autowired
    private IamRoleMapper roleMapper;

    @Autowired
    private IamRolePermissionMapper rolePermissionMapper;

    @Autowired
    private IamUserMapper userMapper;

    @Autowired
    private IamUserRoleMapper userRoleMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Tenant isolation separates Tenant 1001 and 1002 params and rejects cross-tenant header spoofing with 403 T0101")
    void tenantIsolationAndSpoofingGuardEnforced() throws Exception {
        assertThat(tenantCustomizerProvider.getIfAvailable()).isNotNull();

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String key1001 = "it.tenant.1001." + suffix;
        String key1002 = "it.tenant.1002." + suffix;
        String acmeUsername = "acme_it_" + suffix;

        Long param1001Id = null;
        Long param1002Id = null;
        Long roleId = null;
        Long userId = null;

        try {
            // 1. Insert params under Tenant 1001 and Tenant 1002 via TenantContext.executeAsTenant
            InfraParamService.ParamSummary created1001 = TenantContext.executeAsTenant(1001L, () ->
                    paramService.createParam(new InfraParamService.SaveParamCommand(
                            key1001, "星火租户专属参数", "acme-secret-value", "TENANT_IT", false, "T1001")));
            param1001Id = created1001.id();
            assertThat(created1001.tenantId()).isEqualTo(1001L);

            InfraParamService.ParamSummary created1002 = TenantContext.executeAsTenant(1002L, () ->
                    paramService.createParam(new InfraParamService.SaveParamCommand(
                            key1002, "远景租户专属参数", "globex-secret-value", "TENANT_IT", false, "T1002")));
            param1002Id = created1002.id();
            assertThat(created1002.tenantId()).isEqualTo(1002L);

            // 2. Service-level isolation verification: Tenant 1001 NEVER sees Tenant 1002 rows
            List<String> keysFor1001 = TenantContext.executeAsTenant(1001L, () ->
                    paramService.listAllParams().stream().map(InfraParamService.ParamSummary::paramKey).toList());
            assertThat(keysFor1001).contains(key1001).doesNotContain(key1002).doesNotContain("site.welcome");

            List<String> keysFor1002 = TenantContext.executeAsTenant(1002L, () ->
                    paramService.listAllParams().stream().map(InfraParamService.ParamSummary::paramKey).toList());
            assertThat(keysFor1002).contains(key1002).doesNotContain(key1001).doesNotContain("site.welcome");

            // 3. Provision a real Tenant 1001 user with infra:param:read permission
            final Long[] holders = new Long[2];
            TenantContext.runAsTenant(1001L, () -> {
                IamRoleEntity role = new IamRoleEntity();
                role.setRoleCode("ACME_PARAM_READER_" + suffix.toUpperCase());
                role.setRoleName("星火参数只读角色");
                role.setDataScope("ALL");
                role.setStatus("ACTIVE");
                role.setDescription("Stage 3 集成测试角色");
                roleMapper.insert(role);
                holders[0] = role.getId();

                IamRolePermissionEntity rp = new IamRolePermissionEntity();
                rp.setTenantId(1001L);
                rp.setRoleId(role.getId());
                rp.setPermissionId(333L); // infra:param:read
                rolePermissionMapper.insert(rp);

                IamUserEntity user = new IamUserEntity();
                user.setUsername(acmeUsername);
                user.setPasswordHash(SmCryptoToolkit.hashPassword("Acme@2026!"));
                user.setDisplayName("星火集成测试用户");
                user.setStatus("ACTIVE");
                userMapper.insert(user);
                holders[1] = user.getId();

                IamUserRoleEntity ur = new IamUserRoleEntity();
                ur.setTenantId(1001L);
                ur.setUserId(user.getId());
                ur.setRoleId(role.getId());
                userRoleMapper.insert(ur);
            });
            roleId = holders[0];
            userId = holders[1];

            // Login as Tenant 1001 user
            String loginPayload = objectMapper.writeValueAsString(Map.of(
                    "username", acmeUsername,
                    "password", "Acme@2026!",
                    "deviceType", "WEB",
                    "tenantId", 1001L
            ));
            MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                            .header("X-Tenant-Id", "1001")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(loginPayload))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.subject.tenantId").value(1001))
                    .andReturn();
            String acmeToken = objectMapper.readTree(loginRes.getResponse().getContentAsString())
                    .path("data").path("accessToken").asString();

            // 4. Authenticated Tenant 1001 user queries /api/v1/infra/params -> sees ONLY Tenant 1001 record
            MvcResult queryRes = mockMvc.perform(get("/api/v1/infra/params")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + acmeToken)
                            .param("keyword", suffix))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.items[0].paramKey").value(key1001))
                    .andReturn();
            assertThat(queryRes.getResponse().getContentAsString()).doesNotContain(key1002);

            // 5. Cross-tenant spoofing attack: Tenant 1001 user sends X-Tenant-Id: 1002 -> HTTP 403 T0101
            mockMvc.perform(get("/api/v1/infra/params")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + acmeToken)
                            .header("X-Tenant-Id", "1002"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("T0101"));
        } finally {
            if (param1001Id != null) {
                jdbcTemplate.update("DELETE FROM bf_infra_param WHERE id = ?", param1001Id);
            }
            if (param1002Id != null) {
                jdbcTemplate.update("DELETE FROM bf_infra_param WHERE id = ?", param1002Id);
            }
            if (userId != null) {
                jdbcTemplate.update("DELETE FROM bf_iam_user_role WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM bf_iam_user WHERE id = ?", userId);
            }
            if (roleId != null) {
                jdbcTemplate.update("DELETE FROM bf_iam_role_permission WHERE role_id = ?", roleId);
                jdbcTemplate.update("DELETE FROM bf_iam_role WHERE id = ?", roleId);
            }
        }
    }

    @Test
    @DisplayName("Tenant management REST API supports page, create, update, and delete with platform tenant 0 protected")
    void tenantManagementCrudWorks() throws Exception {
        String adminToken = loginAdmin();
        String code = "IT_TEN_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Long createdId = null;

        try {
            // Seed tenants exist (0, 1001, 1002)
            mockMvc.perform(get("/api/v1/tenants")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .param("page", "1")
                            .param("pageSize", "20"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));

            // Create tenant
            MvcResult createRes = mockMvc.perform(post("/api/v1/tenants")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "tenantCode", code,
                                    "tenantName", "集成测试租户",
                                    "contactName", "测试负责人",
                                    "contactPhone", "13900001234",
                                    "packageTier", "PRO",
                                    "maxUsers", 80
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.tenantCode").value(code))
                    .andReturn();
            createdId = objectMapper.readTree(createRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            // Update tenant
            mockMvc.perform(put("/api/v1/tenants/{id}", createdId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "tenantName", "集成测试租户（升级版）",
                                    "packageTier", "ENTERPRISE",
                                    "maxUsers", 500
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.packageTier").value("ENTERPRISE"))
                    .andExpect(jsonPath("$.data.maxUsers").value(500));

            // Deleting platform tenant 0 must be forbidden
            mockMvc.perform(delete("/api/v1/tenants/0")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("A0101"));

            // Delete created tenant
            mockMvc.perform(delete("/api/v1/tenants/{id}", createdId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"));
        } finally {
            if (createdId != null) {
                jdbcTemplate.update("DELETE FROM bf_tenant_account WHERE id = ?", createdId);
            }
        }
    }

    private String loginAdmin() throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "admin",
                                "password", "Admin@2026!",
                                "deviceType", "WEB"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString())
                .path("data").path("accessToken").asString();
    }
}
