package com.bootfather.server;

import com.bootfather.core.framework.api.PageQuery;
import com.bootfather.core.infra.domain.InfraParamEntity;
import com.bootfather.core.infra.mapper.InfraParamMapper;
import com.bootfather.core.infra.service.InfraParamService;
import com.bootfather.core.tenant.filter.TenantResolutionFilter;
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
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 3 多租户关闭态（{@code bootfather.tenant.enabled=false}）单租户零负担回归集成测试。
 */
@SpringBootTest(properties = "bootfather.tenant.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class TenantDisabledIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ObjectProvider<TenantLineInterceptorCustomizer> tenantCustomizerProvider;

    @Autowired
    private ObjectProvider<TenantResolutionFilter> tenantFilterProvider;

    @Autowired
    private InfraParamMapper paramMapper;

    @Autowired
    private InfraParamService paramService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("With bootfather.tenant.enabled=false, tenant interceptor is not loaded and queries span all rows cleanly")
    void disabledMultiTenantModeBootsAndQueriesAcrossTenants() throws Exception {
        assertThat(tenantCustomizerProvider.getIfAvailable()).isNull();
        assertThat(tenantFilterProvider.getIfAvailable()).isNull();

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String keyA = "it.notenant.a." + suffix;
        String keyB = "it.notenant.b." + suffix;

        InfraParamEntity paramA = new InfraParamEntity();
        paramA.setTenantId(1001L);
        paramA.setParamKey(keyA);
        paramA.setParamName("关闭多租户测试A");
        paramA.setParamValue("A");
        paramA.setCategory("IT_SINGLE");
        paramA.setBuiltIn(0);

        InfraParamEntity paramB = new InfraParamEntity();
        paramB.setTenantId(1002L);
        paramB.setParamKey(keyB);
        paramB.setParamName("关闭多租户测试B");
        paramB.setParamValue("B");
        paramB.setCategory("IT_SINGLE");
        paramB.setBuiltIn(0);

        try {
            paramMapper.insert(paramA);
            paramMapper.insert(paramB);

            PageQuery query = new PageQuery();
            query.setKeyword(suffix);
            var page = paramService.pageParams(query, null);
            List<String> keys = page.items().stream().map(InfraParamService.ParamSummary::paramKey).toList();
            assertThat(keys).containsExactlyInAnyOrder(keyA, keyB);

            // HTTP request also succeeds cleanly with zero tenant errors
            MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "admin",
                                    "password", "Admin@2026!",
                                    "deviceType", "WEB"
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            String token = objectMapper.readTree(loginRes.getResponse().getContentAsString())
                    .path("data").path("accessToken").asString();

            mockMvc.perform(get("/api/v1/infra/params")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .param("keyword", suffix))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.total").value(2));
        } finally {
            if (paramA.getId() != null) {
                jdbcTemplate.update("DELETE FROM bf_infra_param WHERE id = ?", paramA.getId());
            }
            if (paramB.getId() != null) {
                jdbcTemplate.update("DELETE FROM bf_infra_param WHERE id = ?", paramB.getId());
            }
        }
    }
}
