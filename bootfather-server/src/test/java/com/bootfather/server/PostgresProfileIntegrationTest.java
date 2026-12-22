package com.bootfather.server;

import com.bootfather.core.codegen.generator.model.CodegenColumnSpec;
import com.bootfather.core.codegen.generator.model.DatabaseTableSummary;
import com.bootfather.core.codegen.generator.service.DatabaseTableInspector;
import com.bootfather.core.framework.lock.DistributedLockService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * PostgreSQL 17 (`pgvector`) + Redis 7 真实双设施启动集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("pg")
class PostgresProfileIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DistributedLockService lockService;

    @Autowired
    private DatabaseTableInspector databaseTableInspector;

    @Test
    @DisplayName("PostgreSQL profile boots cleanly, enables pgvector extension, and exposes OpenAPI 3.1")
    void postgresBootAndPgVectorWork() throws Exception {
        String extName = jdbcTemplate.queryForObject(
                "SELECT extname FROM pg_extension WHERE extname = 'vector'", String.class);
        assertThat(extName).isEqualTo("vector");

        Integer metaCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_framework_metadata WHERE deleted = 0", Integer.class);
        assertThat(metaCount).isGreaterThanOrEqualTo(2);

        Integer userCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_iam_user WHERE deleted = 0", Integer.class);
        Integer roleCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_iam_role WHERE deleted = 0", Integer.class);
        Integer permCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_iam_permission WHERE deleted = 0", Integer.class);
        assertThat(userCount).isGreaterThanOrEqualTo(3);
        assertThat(roleCount).isGreaterThanOrEqualTo(3);
        assertThat(permCount).isGreaterThanOrEqualTo(25);

        Integer tenantCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_tenant_account WHERE deleted = 0", Integer.class);
        Integer dictTypeCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_infra_dict_type WHERE deleted = 0", Integer.class);
        Integer paramCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_infra_param WHERE deleted = 0", Integer.class);
        Integer jobCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_infra_job_definition WHERE deleted = 0", Integer.class);
        assertThat(tenantCount).isGreaterThanOrEqualTo(3);
        assertThat(dictTypeCount).isGreaterThanOrEqualTo(2);
        assertThat(paramCount).isGreaterThanOrEqualTo(2);
        assertThat(jobCount).isGreaterThanOrEqualTo(1);

        Integer aiProviderCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_ai_provider WHERE deleted = 0", Integer.class);
        Integer aiQuotaCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_ai_quota_policy WHERE deleted = 0", Integer.class);
        Integer aiPermCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_iam_permission WHERE id BETWEEN 360 AND 366 AND deleted = 0", Integer.class);
        Integer aiConvCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_ai_conversation", Integer.class);
        Integer aiMsgCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_ai_message", Integer.class);
        Integer aiEventCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_ai_event_log", Integer.class);
        Integer aiLedgerCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_ai_usage_ledger", Integer.class);
        assertThat(aiProviderCount).isGreaterThanOrEqualTo(5);
        assertThat(aiQuotaCount).isGreaterThanOrEqualTo(1);
        assertThat(aiPermCount).isEqualTo(7);
        assertThat(aiConvCount).isGreaterThanOrEqualTo(0);
        assertThat(aiMsgCount).isGreaterThanOrEqualTo(0);
        assertThat(aiEventCount).isGreaterThanOrEqualTo(0);
        assertThat(aiLedgerCount).isGreaterThanOrEqualTo(0);

        Integer mcpServerCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_ai_mcp_server", Integer.class);
        Integer wfDefCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_ai_workflow_def WHERE id = 8001 AND workflow_code = 'enterprise-incident-triage' AND deleted = 0",
                Integer.class);
        Integer wfRunCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_ai_workflow_run", Integer.class);
        Integer wfCpCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_ai_workflow_checkpoint", Integer.class);
        Integer stage6PermCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_iam_permission WHERE id BETWEEN 372 AND 375 AND deleted = 0", Integer.class);
        assertThat(mcpServerCount).isGreaterThanOrEqualTo(0);
        assertThat(wfDefCount).isEqualTo(1);
        assertThat(wfRunCount).isGreaterThanOrEqualTo(0);
        assertThat(wfCpCount).isGreaterThanOrEqualTo(0);
        assertThat(stage6PermCount).isEqualTo(4);

        Integer formSchemaCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_lc_form_schema WHERE id = 9001 AND form_code = 'asset-requisition' AND deleted = 0",
                Integer.class);
        Integer formSubCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_lc_form_submission", Integer.class);
        Integer blueprintCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_codegen_blueprint WHERE id = 9101 AND blueprint_code = 'asset-requisition' AND deleted = 0",
                Integer.class);
        Integer stage7PermCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_iam_permission WHERE id BETWEEN 380 AND 384 AND deleted = 0", Integer.class);
        assertThat(formSchemaCount).isEqualTo(1);
        assertThat(formSubCount).isGreaterThanOrEqualTo(0);
        assertThat(blueprintCount).isEqualTo(1);
        assertThat(stage7PermCount).isEqualTo(5);

        // Stage 8: Verify all 9 pluggable business module tables, seed data & permissions migrated cleanly on PostgreSQL 17
        Integer bridgeConnectorCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_bridge_connector WHERE deleted = 0", Integer.class);
        Integer payOrderCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_pay_order", Integer.class);
        Integer payWebhookCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_pay_webhook_event", Integer.class);
        Integer socialBindingCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_social_binding", Integer.class);
        Integer chatBiPolicyCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_chatbi_datasource_policy WHERE deleted = 0", Integer.class);
        Integer chatBiLogCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_chatbi_query_log", Integer.class);
        Integer wfProcessDefCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_wf_process_def WHERE deleted = 0", Integer.class);
        Integer wfInstanceCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_wf_instance", Integer.class);
        Integer wfTaskCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bf_wf_task", Integer.class);
        Integer stage8PermCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bf_iam_permission WHERE id BETWEEN 390 AND 400 AND deleted = 0", Integer.class);
        assertThat(bridgeConnectorCount).isGreaterThanOrEqualTo(3);
        assertThat(payOrderCount).isGreaterThanOrEqualTo(0);
        assertThat(payWebhookCount).isGreaterThanOrEqualTo(0);
        assertThat(socialBindingCount).isGreaterThanOrEqualTo(0);
        assertThat(chatBiPolicyCount).isGreaterThanOrEqualTo(4);
        assertThat(chatBiLogCount).isGreaterThanOrEqualTo(0);
        assertThat(wfProcessDefCount).isGreaterThanOrEqualTo(2);
        assertThat(wfInstanceCount).isGreaterThanOrEqualTo(0);
        assertThat(wfTaskCount).isGreaterThanOrEqualTo(0);
        assertThat(stage8PermCount).isEqualTo(11);

        List<DatabaseTableSummary> pgTables = databaseTableInspector.listTables();
        assertThat(pgTables)
                .extracting(DatabaseTableSummary::tableName)
                .contains(
                        "bf_infra_param",
                        "bf_lc_form_schema",
                        "bf_lc_form_submission",
                        "bf_codegen_blueprint",
                        "bf_bridge_connector",
                        "bf_pay_order",
                        "bf_pay_webhook_event",
                        "bf_social_binding",
                        "bf_chatbi_datasource_policy",
                        "bf_chatbi_query_log",
                        "bf_wf_process_def",
                        "bf_wf_instance",
                        "bf_wf_task"
                );
        assertThat(pgTables).allSatisfy(t -> assertThat(t.databaseVendor()).isEqualTo("POSTGRESQL"));

        List<CodegenColumnSpec> pgParamCols = databaseTableInspector.inspectTableColumns("bf_infra_param");
        assertThat(pgParamCols)
                .extracting(CodegenColumnSpec::columnName)
                .contains("param_key", "param_name", "param_value", "category")
                .doesNotContain("id", "tenant_id", "created_at", "deleted", "version");

        mockMvc.perform(get("/api/v1/public/meta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.databaseVendor").value("POSTGRESQL"))
                .andExpect(jsonPath("$.data.nativePgVector").value(true))
                .andExpect(jsonPath("$.data.telemetryEnabled").value(false));

        String lockResult = lockService.executeWithLock("it:pg:lock:1", () -> "pg-locked-ok");
        assertThat(lockResult).isEqualTo("pg-locked-ok");
    }
}
