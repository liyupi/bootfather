package com.bootfather.module.chatbi.service;

import com.bootfather.core.ai.service.AiGatewayService;
import com.bootfather.core.ai.service.AiProviderService;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.tenant.context.TenantContext;
import com.bootfather.module.chatbi.domain.ChatBiPolicyEntity;
import com.bootfather.module.chatbi.domain.ChatBiQueryLogEntity;
import com.bootfather.module.chatbi.mapper.ChatBiPolicyMapper;
import com.bootfather.module.chatbi.mapper.ChatBiQueryLogMapper;
import com.bootfather.module.chatbi.model.ChatBiAskRequest;
import com.bootfather.module.chatbi.model.ChatBiAskResponse;
import com.bootfather.module.chatbi.model.ChatBiPolicyView;
import com.bootfather.module.chatbi.model.SaveChatBiPolicyCommand;
import com.bootfather.module.chatbi.model.SqlValidationResult;
import com.bootfather.module.chatbi.security.ChatBiSqlAstValidator;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ChatBI Text-to-SQL Schema 提示词、SQL 提取清洗、确定性模板与 LLM 降级链路单元测试。
 */
@ExtendWith(MockitoExtension.class)
class ChatBiServiceTest {

    @Mock
    private ChatBiPolicyMapper policyMapper;

    @Mock
    private ChatBiQueryLogMapper queryLogMapper;

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private AiGatewayService aiGatewayService;

    @Mock
    private AiProviderService aiProviderService;

    @Mock
    private ObjectProvider<AiGatewayService> aiGatewayServiceProvider;

    @Mock
    private ObjectProvider<AiProviderService> aiProviderServiceProvider;

    private ChatBiSqlAstValidator astValidator;
    private ChatBiService chatBiService;
    private AuthSubject adminSubject;
    private List<ChatBiPolicyEntity> seededPolicies;

    @BeforeEach
    void setUp() {
        astValidator = new ChatBiSqlAstValidator();
        when(aiGatewayServiceProvider.getIfAvailable()).thenReturn(aiGatewayService);
        when(aiProviderServiceProvider.getIfAvailable()).thenReturn(aiProviderService);
        chatBiService = new ChatBiService(
                policyMapper,
                queryLogMapper,
                astValidator,
                jdbcTemplate,
                aiGatewayServiceProvider,
                aiProviderServiceProvider
        );

        adminSubject = new AuthSubject(
                400L,
                "admin",
                "平台超级管理员",
                0L,
                100L,
                Set.of(100L, 101L, 102L),
                List.of("SUPER_ADMIN"),
                List.of("plugin:chatbi:read", "plugin:chatbi:write"),
                DataScopeLevel.ALL,
                "WEB"
        );

        // 与 Flyway V8 种子策略完全一致的 4 张白名单表（绝不暴露 bf_iam_user）
        seededPolicies = List.of(
                policy(
                        "bf_ai_usage_ledger",
                        "AI Token 用量账本",
                        "SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER",
                        "id,tenant_id,user_id,department_id,provider_code,model_name,"
                                + "prompt_tokens,completion_tokens,total_tokens,usage_date,created_at",
                        "",
                        "按模型、提供方、部门与日期统计平台 AI Token 消耗与调用次数"
                ),
                policy(
                        "bf_iam_department",
                        "组织部门架构表",
                        "SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER",
                        "id,tenant_id,parent_id,dept_code,dept_name,leader_name,sort_order,status,deleted,created_at",
                        "",
                        "企业多级部门组织架构清单（已隔离用户口令与手机号表）"
                ),
                policy(
                        "bf_infra_job_execution",
                        "定时任务执行历史",
                        "SUPER_ADMIN,DEPT_MANAGER",
                        "id,tenant_id,job_id,job_code,status,duration_ms,output_message,executed_at",
                        "",
                        "集群分布式定时任务执行状态与耗时统计"
                ),
                policy(
                        "bf_rag_knowledge_base",
                        "权限知识库目录",
                        "SUPER_ADMIN,DEPT_MANAGER,STAFF_MEMBER",
                        "id,tenant_id,kb_code,kb_name,description,department_id,visibility_scope,"
                                + "embedding_provider,document_count,chunk_count,status,deleted,created_at",
                        "owner_user_id,allowed_roles",
                        "企业知识库文档量与向量切片规模统计（屏蔽敏感权限配置列）"
                )
        );

        lenient().when(jdbcTemplate.getDataSource()).thenReturn(null);
        lenient().doAnswer(invocation -> {
            ChatBiQueryLogEntity entity = invocation.getArgument(0);
            entity.setId(9001L);
            return 1;
        }).when(queryLogMapper).insert(any(ChatBiQueryLogEntity.class));
    }

    @Test
    @DisplayName("Schema prompt explicitly documents VARCHAR 'ACTIVE'/'DISABLED' & 'SUCCESS'/'FAILED' enums and whitelist")
    void schemaPromptShouldDocumentVarcharStatusEnumsAndAuthorizedTablesOnly() {
        Map<String, ChatBiPolicyEntity> authorized = astValidator.filterAuthorizedPolicies(adminSubject, seededPolicies);

        String prompt = chatBiService.buildSqlGenerationSystemPrompt(authorized);

        assertThat(prompt)
                .contains("status = 'ACTIVE'")
                .contains("'ACTIVE'")
                .contains("'DISABLED'")
                .contains("'SUCCESS'")
                .contains("'FAILED'")
                .contains("deleted = 0")
                .contains("NEVER compare status to integer 1 or 0")
                .contains("ONLY query tables listed under Authorized Tables")
                .contains("- bf_iam_department")
                .contains("- bf_ai_usage_ledger")
                .contains("- bf_rag_knowledge_base")
                .contains("- bf_infra_job_execution")
                .doesNotContain("- bf_iam_user");
        // deniedColumns must never leak into columnSchema metadata
        String kbSection = prompt.substring(prompt.indexOf("- bf_rag_knowledge_base"));
        String kbColumnSchemaLine = kbSection.lines()
                .filter(line -> line.contains("columnSchema:"))
                .findFirst()
                .orElse("");
        assertThat(kbColumnSchemaLine)
                .contains("status VARCHAR(32) enum 'ACTIVE'/'DISABLED'")
                .contains("'ROLE_RESTRICTED'")
                .doesNotContain("owner_user_id")
                .doesNotContain("allowed_roles");
    }

    @Test
    @DisplayName("LLM SQL extractor cleanly strips markdown fences, think tags, labels, and trailing semicolons")
    void extractSqlFromLlmOutputShouldStripMarkdownFencesAndTrailingSemicolons() {
        String fencedSql = """
                Here is the query:
                ```sql
                SELECT dept_name, sort_order
                FROM bf_iam_department
                WHERE deleted = 0 AND status = 'ACTIVE'
                ORDER BY sort_order ASC
                LIMIT 50;
                ```
                """;
        assertThat(chatBiService.extractSqlFromLlmOutput(fencedSql))
                .isEqualTo("SELECT dept_name, sort_order\nFROM bf_iam_department\n"
                        + "WHERE deleted = 0 AND status = 'ACTIVE'\nORDER BY sort_order ASC\nLIMIT 50");

        String reasoningWrapped = "<think>bf_iam_department.status is 'ACTIVE', not 1.</think>\n"
                + "```mysql\nSELECT dept_name, sort_order FROM bf_iam_department WHERE status = 'ACTIVE';;\n```";
        assertThat(chatBiService.extractSqlFromLlmOutput(reasoningWrapped))
                .isEqualTo("SELECT dept_name, sort_order FROM bf_iam_department WHERE status = 'ACTIVE'");

        String unclosedFence = "```postgresql\nSELECT status, COUNT(*) AS cnt FROM bf_infra_job_execution GROUP BY status;";
        assertThat(chatBiService.extractSqlFromLlmOutput(unclosedFence))
                .isEqualTo("SELECT status, COUNT(*) AS cnt FROM bf_infra_job_execution GROUP BY status");

        String inlineCode = "`SQL: SELECT model_name, SUM(total_tokens) FROM bf_ai_usage_ledger GROUP BY model_name;`";
        assertThat(chatBiService.extractSqlFromLlmOutput(inlineCode))
                .isEqualTo("SELECT model_name, SUM(total_tokens) FROM bf_ai_usage_ledger GROUP BY model_name");

        // Internal semicolon of a stacked injection MUST stay intact so AST strictly blocks it
        String stacked = "```sql\nSELECT dept_name FROM bf_iam_department; DROP TABLE bf_iam_user;\n```";
        String extractedStacked = chatBiService.extractSqlFromLlmOutput(stacked);
        assertThat(extractedStacked).contains(";");
        assertThat(astValidator.inspect(adminSubject, extractedStacked, seededPolicies).safe()).isFalse();
    }

    @Test
    @DisplayName("All starter analytics questions generate valid AST-approved SQL with status = 'ACTIVE' & deleted = 0")
    void allStarterAnalyticsQuestionsShouldGenerateValidAstApprovedSql() {
        Map<String, ChatBiPolicyEntity> authorized = astValidator.filterAuthorizedPolicies(adminSubject, seededPolicies);

        Map<String, String> expectedTableByQuestion = new LinkedHashMap<>();
        expectedTableByQuestion.put("各部门用户分布", "bf_iam_department");
        expectedTableByQuestion.put("按部门统计系统用户数量分布并绘制柱状图", "bf_iam_department");
        expectedTableByQuestion.put("统计各部门数量", "bf_iam_department");
        expectedTableByQuestion.put("查看各部门组织架构分布", "bf_iam_department");
        expectedTableByQuestion.put("模型 Token 消耗占比", "bf_ai_usage_ledger");
        expectedTableByQuestion.put("按模型统计 AI 网关请求次数与 Token 消耗占比", "bf_ai_usage_ledger");
        expectedTableByQuestion.put("各知识库文档与切片统计", "bf_rag_knowledge_base");
        expectedTableByQuestion.put("近期定时任务执行状态", "bf_infra_job_execution");
        expectedTableByQuestion.put("Failed scheduled job executions", "bf_infra_job_execution");

        for (Map.Entry<String, String> entry : expectedTableByQuestion.entrySet()) {
            String question = entry.getKey();
            String expectedTable = entry.getValue();

            String sql = chatBiService.generateDeterministicSql(question, authorized);
            SqlValidationResult validated = astValidator.validateOrThrow(adminSubject, sql, seededPolicies);

            assertThat(validated.safe()).as("Question '%s' generated SQL: %s", question, sql).isTrue();
            assertThat(validated.referencedTables()).containsExactly(expectedTable);

            if ("bf_iam_department".equals(expectedTable) || "bf_rag_knowledge_base".equals(expectedTable)) {
                assertThat(sql)
                        .as("Question '%s' must filter active rows with string status = 'ACTIVE' and deleted = 0", question)
                        .contains("deleted = 0")
                        .contains("status = 'ACTIVE'")
                        .doesNotContain("status = 1");
            }
        }
    }

    @Test
    @DisplayName("ask() strips LLM markdown fences and passes schema prompt documenting 'ACTIVE' status")
    void askShouldUseFencedLlmSqlWhenSafeAndValid() {
        enableRealDeepSeekProvider();
        when(policyMapper.selectList(any())).thenReturn(seededPolicies);
        when(aiGatewayService.complete(any(), any())).thenReturn(mockReply("""
                ```sql
                SELECT dept_name, sort_order FROM bf_iam_department
                WHERE deleted = 0 AND status = 'ACTIVE'
                ORDER BY sort_order ASC LIMIT 20;
                ```
                """));
        List<Map<String, Object>> deptRows = List.of(
                Map.of("dept_name", "BootFather 总部", "sort_order", 1),
                Map.of("dept_name", "研发工程中心", "sort_order", 2),
                Map.of("dept_name", "财务合规中心", "sort_order", 3)
        );
        when(jdbcTemplate.queryForList(any())).thenReturn(deptRows);

        ChatBiAskResponse response = chatBiService.ask(
                adminSubject, new ChatBiAskRequest("各部门用户分布", null, "bar"));

        ArgumentCaptor<AiGatewayService.AiChatRequest> reqCaptor =
                ArgumentCaptor.forClass(AiGatewayService.AiChatRequest.class);
        verify(aiGatewayService).complete(any(), reqCaptor.capture());
        assertThat(reqCaptor.getValue().systemPrompt())
                .contains("status = 'ACTIVE'")
                .contains("NEVER compare status to integer 1 or 0");

        assertThat(response.rowCount()).isEqualTo(3);
        assertThat(response.referencedTables()).containsExactly("bf_iam_department");
        assertThat(response.sql()).contains("status = 'ACTIVE'").doesNotContain("```");
    }

    @Test
    @DisplayName("ask() falls back to safe deterministic SQL when LLM emits integer status = 1 or unauthorized table")
    void askShouldFallbackWhenLlmEmitsIntegerStatusOrUnauthorizedTable() {
        enableRealDeepSeekProvider();
        when(policyMapper.selectList(any())).thenReturn(seededPolicies);
        // 模拟真实线上 DeepSeek 生成错误整数 status = 1 的场景
        when(aiGatewayService.complete(any(), any())).thenReturn(mockReply(
                "SELECT dept_name, sort_order FROM bf_iam_department WHERE deleted = 0 AND status = 1 LIMIT 50"));
        when(jdbcTemplate.queryForList(any())).thenReturn(List.of(
                Map.of("dept_name", "BootFather 总部", "sort_order", 1)
        ));

        ChatBiAskResponse response = chatBiService.ask(
                adminSubject, new ChatBiAskRequest("各部门用户分布", null, "bar"));

        assertThat(response.sql())
                .contains("bf_iam_department")
                .contains("status = 'ACTIVE'")
                .contains("deleted = 0")
                .doesNotContain("status = 1");
        assertThat(response.rowCount()).isEqualTo(1);

        // 模拟 LLM 幻觉引用未授权的 bf_iam_user 表 -> AST 预检拦截后安全降级至已授权白名单模板
        when(aiGatewayService.complete(any(), any())).thenReturn(mockReply(
                "SELECT d.dept_name, COUNT(u.id) AS cnt FROM bf_iam_department d "
                        + "LEFT JOIN bf_iam_user u ON u.department_id = d.id GROUP BY d.dept_name"));

        ChatBiAskResponse unauthorizedFallback = chatBiService.ask(
                adminSubject, new ChatBiAskRequest("各部门用户分布", null, "bar"));

        assertThat(unauthorizedFallback.referencedTables()).containsExactly("bf_iam_department");
        assertThat(unauthorizedFallback.sql())
                .contains("status = 'ACTIVE'")
                .doesNotContain("bf_iam_user");
    }

    @Test
    @DisplayName("ask() falls back cleanly to safe deterministic template when LLM-generated SQL fails JDBC execution")
    void askShouldFallbackToDeterministicTemplateWhenLlmSqlFailsJdbcExecution() {
        enableRealDeepSeekProvider();
        when(policyMapper.selectList(any())).thenReturn(seededPolicies);
        when(aiGatewayService.complete(any(), any())).thenReturn(mockReply(
                "SELECT dept_name, COUNT(id) AS cnt FROM bf_iam_department WHERE deleted = 0 AND status = 'ACTIVE'"));

        when(jdbcTemplate.queryForList(argThat((String sql) -> sql != null && sql.contains("COUNT(id)"))))
                .thenThrow(new BadSqlGrammarException("chatbi", "SELECT ...",
                        new java.sql.SQLException("ONLY_FULL_GROUP_BY violation")));
        when(jdbcTemplate.queryForList(argThat((String sql) -> sql != null && sql.contains("sort_order"))))
                .thenReturn(List.of(
                        Map.of("dept_name", "BootFather 总部", "sort_order", 1),
                        Map.of("dept_name", "研发工程中心", "sort_order", 2)
                ));

        ChatBiAskResponse response = chatBiService.ask(
                adminSubject, new ChatBiAskRequest("统计各部门数量", null, "bar"));

        assertThat(response.rowCount()).isEqualTo(2);
        assertThat(response.sql())
                .contains("bf_iam_department")
                .contains("deleted = 0")
                .contains("status = 'ACTIVE'");
    }

    @Test
    @DisplayName("ask() NEVER falls back for user-supplied unsafe customSql and strictly rejects with AI0301")
    void askShouldStrictlyRejectUnsafeCustomSqlWithAi0301() {
        when(policyMapper.selectList(any())).thenReturn(seededPolicies);

        assertThatThrownBy(() -> chatBiService.ask(
                adminSubject, new ChatBiAskRequest("危险测试", "DELETE FROM bf_iam_user", "bar")))
                .isInstanceOf(BootFatherException.class)
                .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                        .isEqualTo(StandardErrorCode.AI_CHATBI_UNSAFE_SQL));

        verify(jdbcTemplate, never()).queryForList(any());
        verify(aiGatewayService, never()).complete(any(), any());
        ArgumentCaptor<ChatBiQueryLogEntity> logCaptor = ArgumentCaptor.forClass(ChatBiQueryLogEntity.class);
        verify(queryLogMapper).insert(logCaptor.capture());
        assertThat(logCaptor.getValue().getStatus()).isEqualTo("BLOCKED");
    }

    @Test
    @DisplayName("Dynamic JDBC DatabaseMetaData fallback provides real column metadata for custom tables")
    void shouldFallbackToJdbcMetadataForCustomBusinessTables() throws Exception {
        DataSource dataSource = org.mockito.Mockito.mock(DataSource.class);
        Connection conn = org.mockito.Mockito.mock(Connection.class);
        DatabaseMetaData meta = org.mockito.Mockito.mock(DatabaseMetaData.class);
        ResultSet rs = org.mockito.Mockito.mock(ResultSet.class);

        when(jdbcTemplate.getDataSource()).thenReturn(dataSource);
        when(dataSource.getConnection()).thenReturn(conn);
        when(conn.getCatalog()).thenReturn("bootfather");
        when(conn.getSchema()).thenReturn(null);
        when(conn.getMetaData()).thenReturn(meta);
        when(meta.getColumns("bootfather", null, "biz_sales_order", null)).thenReturn(rs);
        when(rs.next()).thenReturn(true, true, true, false);
        when(rs.getString("COLUMN_NAME")).thenReturn("order_no", "amount_cents", "password_hash");
        when(rs.getString("TYPE_NAME")).thenReturn("VARCHAR", "BIGINT", "VARCHAR");
        when(rs.getInt("COLUMN_SIZE")).thenReturn(64, 19, 128);
        when(rs.getString("REMARKS")).thenReturn("订单号", "金额分", "敏感密文");

        ChatBiPolicyEntity customPolicy = policy(
                "biz_sales_order", "销售订单表", "*", "*", "", "自定义业务订单表");
        String prompt = chatBiService.buildSqlGenerationSystemPrompt(Map.of("biz_sales_order", customPolicy));

        assertThat(prompt)
                .contains("order_no VARCHAR(64)")
                .contains("amount_cents BIGINT(19)")
                .doesNotContain("password_hash");
    }

    @Test
    @DisplayName("exportExcel returns a valid FastExcel .xlsx binary for validated read-only query")
    void shouldExportValidatedQueryResultAsXlsx() {
        when(policyMapper.selectList(any())).thenReturn(seededPolicies);
        when(jdbcTemplate.queryForList(any())).thenReturn(List.of(
                Map.of("dept_name", "研发中心", "sort_order", 1),
                Map.of("dept_name", "财务中心", "sort_order", 2)
        ));

        byte[] xlsx = chatBiService.exportExcel(
                adminSubject, new ChatBiAskRequest("查看各部门组织架构分布", null, "bar"));

        assertThat(xlsx).isNotNull().hasSizeGreaterThan(500);
        // ZIP magic header PK\x03\x04 verifies genuine OOXML .xlsx container
        assertThat(xlsx[0]).isEqualTo((byte) 'P');
        assertThat(xlsx[1]).isEqualTo((byte) 'K');
        assertThat(new ByteArrayInputStream(xlsx)).isNotNull();
    }

    @Test
    @DisplayName("P0-6 & P1-7: Non-platform tenants cannot register policies on global/secret tables; maxRows & remark work")
    void nonPlatformTenantBlockedFromGlobalSecretTablesAndRemarkMaxRowsSupported() {
        TenantContext.runAsTenant(1001L, () -> {
            for (String forbiddenTable : List.of(
                    "bf_tenant_account", "bf_tenant_package", "bf_iam_permission",
                    "bf_infra_storage_config", "bf_ai_provider",
                    "bf_social_provider_config", "bf_pay_channel_config")) {
                assertThatThrownBy(() -> chatBiService.createPolicy(new SaveChatBiPolicyCommand(
                        forbiddenTable, "禁止表", "*", "*", "", "", true, 100, "test")))
                        .isInstanceOf(BootFatherException.class)
                        .satisfies(ex -> assertThat(((BootFatherException) ex).getErrorCode())
                                .isEqualTo(StandardErrorCode.AUTH_FORBIDDEN));
            }
        });

        when(policyMapper.selectCount(any())).thenReturn(0L);
        ChatBiPolicyView created = chatBiService.createPolicy(new SaveChatBiPolicyCommand(
                "biz_custom_sales", "销售台账", "*", "id,amount", "", null, true, 50, "自定义备注"));
        assertThat(created.maxRows()).isEqualTo(50);
        assertThat(created.remark()).isEqualTo("自定义备注");
        assertThat(created.description()).isEqualTo("自定义备注");
    }

    private void enableRealDeepSeekProvider() {
        when(aiProviderService.listEnabledModelOptions()).thenReturn(List.of(
                new AiProviderService.AiModelOption("deepseek-chat", "DeepSeek 官方模型", "DEEPSEEK", "deepseek-chat", 10)
        ));
    }

    private AiGatewayService.AiChatReply mockReply(String content) {
        return new AiGatewayService.AiChatReply(
                1L, 1L, 1L, content, "deepseek-chat", "deepseek-chat",
                120, 40, 160, 0, false, 200L, "OK", "trace-test"
        );
    }

    private ChatBiPolicyEntity policy(String tableName,
                                      String tableAlias,
                                      String allowedRoles,
                                      String allowedColumns,
                                      String deniedColumns,
                                      String description) {
        ChatBiPolicyEntity entity = new ChatBiPolicyEntity();
        entity.setTableName(tableName);
        entity.setTableAlias(tableAlias);
        entity.setAllowedRoles(allowedRoles);
        entity.setAllowedColumns(allowedColumns);
        entity.setDeniedColumns(deniedColumns);
        entity.setDescription(description);
        entity.setEnabled(1);
        return entity;
    }
}
