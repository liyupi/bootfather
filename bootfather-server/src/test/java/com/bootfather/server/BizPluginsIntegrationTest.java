package com.bootfather.server;

import com.bootfather.core.ai.mcp.model.McpToolDescriptor;
import com.bootfather.core.ai.mcp.seam.HighRiskToolApprovalSeam;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.model.DataScopeLevel;
import com.bootfather.module.pay.config.PayPluginProperties;
import com.bootfather.module.pay.provider.HmacSignatureSupport;
import com.bootfather.module.workflow.adapter.WorkflowHighRiskToolApprovalAdapter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.hamcrest.Matchers;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 8 五大可插拔业务扩展插件端到端集成测试（MySQL 8 + Redis 7）。
 *
 * <p>覆盖外部 AI 桥接（Dify/RAGFlow/百炼 + PII 脱敏与审计）、ChatBI AST 只读安全门禁与 ECharts、
 * 统一聚合支付与幂等 HMAC Webhook、企业社交 SSO 与群机器人、轻量审批会签及高危 MCP 工具 HITL 桥接。</p>
 */
@SpringBootTest(properties = {
        "bootfather.plugins.ai-bridge.enabled=true",
        "bootfather.plugins.chatbi.enabled=true",
        "bootfather.plugins.pay.enabled=true",
        "bootfather.plugins.social-sso.enabled=true",
        "bootfather.plugins.workflow.enabled=true",
        "bootfather.plugins.pay.allow-dev-webhook-hmac=true",
        "bootfather.security.outbound.allowed-hosts=localhost,127.0.0.1"
})
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class BizPluginsIntegrationTest {

    private static final String TEST_WEBHOOK_EVENT_ID = "evt-it-001";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PayPluginProperties payProperties;

    @Autowired
    private HighRiskToolApprovalSeam highRiskToolApprovalSeam;

    @Test
    @DisplayName("1. AI Bridge: invoke dify-support-flow (mock://) redacts PII phone and writes bf_ai_event_log")
    void aiBridgeInvokeRedactsPiiAndLogsAuditEvent() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        Long eventLogId = null;

        try {
            MvcResult listRes = mockMvc.perform(get("/api/v1/plugins/ai-bridge/connectors")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.length()").value(Matchers.greaterThanOrEqualTo(3)))
                    .andReturn();

            Long difyConnectorId = null;
            for (JsonNode item : objectMapper.readTree(listRes.getResponse().getContentAsString()).path("data")) {
                if ("dify-support-flow".equals(item.path("connectorCode").asString())) {
                    difyConnectorId = item.path("id").asLong();
                    break;
                }
            }
            assertThat(difyConnectorId).isNotNull();

            MvcResult invokeRes = mockMvc.perform(post("/api/v1/plugins/ai-bridge/connectors/{id}/invoke", difyConnectorId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "query", "请帮我联系客户手机号13812345678跟进工单进度",
                                    "inputs", Map.of("contactPhone", "13900139000", "priority", "HIGH")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.connectorCode").value("dify-support-flow"))
                    .andExpect(jsonPath("$.data.platformType").value("DIFY_WORKFLOW"))
                    .andExpect(jsonPath("$.data.simulated").value(true))
                    .andExpect(jsonPath("$.data.piiRedactedCount").value(Matchers.greaterThanOrEqualTo(2)))
                    .andExpect(jsonPath("$.data.sanitizedQuery").value(Matchers.containsString("[REDACTED_PHONE]")))
                    .andExpect(jsonPath("$.data.eventLogId").value(Matchers.matchesPattern("^\\d{18,20}$")))
                    .andReturn();

            JsonNode data = objectMapper.readTree(invokeRes.getResponse().getContentAsString()).path("data");
            assertThat(data.path("sanitizedQuery").asString()).doesNotContain("13812345678");
            assertThat(data.path("outputText").asString()).doesNotContain("13812345678");
            eventLogId = data.path("eventLogId").asLong();

            Integer auditRowCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_ai_event_log WHERE id = ? AND provider_code = 'bridge:dify-support-flow' "
                            + "AND pii_redacted_count >= 1 AND status = 'SUCCESS'",
                    Integer.class, eventLogId);
            assertThat(auditRowCount).isEqualTo(1);
        } finally {
            if (eventLogId != null) {
                jdbcTemplate.update("DELETE FROM bf_ai_event_log WHERE id = ?", eventLogId);
            }
        }
    }

    @Test
    @DisplayName("2. ChatBI: safe ask returns SQL, rows & ECharts option; dangerous SQL rejected with HTTP 403 AI0301")
    void chatBiSafeAskAndAstSecurityBlocking() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String staffToken = login("fin_staff", "Staff@2026!");
        List<Long> createdLogIds = new ArrayList<>();

        try (OfflineAiProviderTestGuard ignored = OfflineAiProviderTestGuard.isolate(jdbcTemplate)) {
            // Safe natural language ask by normal employee (verifies RBAC grant 393 + valid ECharts output)
            MvcResult safeRes = mockMvc.perform(post("/api/v1/plugins/chatbi/ask")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "question", "查看各部门组织架构分布",
                                    "chartType", "bar"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.sql").isNotEmpty())
                    .andExpect(jsonPath("$.data.generatedSql").isNotEmpty())
                    .andExpect(jsonPath("$.data.rowCount").value(Matchers.greaterThanOrEqualTo(3)))
                    .andExpect(jsonPath("$.data.rows.length()").value(Matchers.greaterThanOrEqualTo(3)))
                    .andExpect(jsonPath("$.data.echartsOption.title.text").isNotEmpty())
                    .andExpect(jsonPath("$.data.echartsOption.xAxis.data.length()").value(Matchers.greaterThanOrEqualTo(3)))
                    .andExpect(jsonPath("$.data.echartsOption.series.length()").value(Matchers.greaterThanOrEqualTo(1)))
                    .andReturn();

            JsonNode safeData = objectMapper.readTree(safeRes.getResponse().getContentAsString()).path("data");
            if (safeData.path("queryLogId").isNumber()) {
                createdLogIds.add(safeData.path("queryLogId").asLong());
            }

            // All 5 dangerous / unauthorized SQL attempts must be rejected with HTTP 403 AI0301
            List<String> dangerousSqls = List.of(
                    "DELETE FROM bf_iam_user",
                    "UPDATE bf_ai_usage_ledger SET total_tokens=0",
                    "SELECT * FROM bf_iam_user",
                    "SELECT password_hash FROM bf_iam_user",
                    "SELECT 1; DROP TABLE bf_iam_user"
            );

            Integer blockedBefore = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_chatbi_query_log WHERE status = 'BLOCKED'", Integer.class);

            for (String dangerousSql : dangerousSqls) {
                mockMvc.perform(post("/api/v1/plugins/chatbi/ask")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "question", "AST 安全拦截测试",
                                        "customSql", dangerousSql
                                ))))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("AI0301"));
            }

            Integer blockedAfter = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_chatbi_query_log WHERE status = 'BLOCKED'", Integer.class);
            assertThat(blockedAfter).isEqualTo((blockedBefore == null ? 0 : blockedBefore) + dangerousSqls.size());
        } finally {
            for (Long id : createdLogIds) {
                jdbcTemplate.update("DELETE FROM bf_chatbi_query_log WHERE id = ?", id);
            }
            jdbcTemplate.update("DELETE FROM bf_chatbi_query_log WHERE question = 'AST 安全拦截测试'");
        }
    }

    @Test
    @DisplayName("3. Pay Center: create WECHAT_PAY order, reject bad HMAC, idempotent webhook evt-it-001, refund & reconcile")
    void payCenterOrderWebhookIdempotencyRefundAndReconcile() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String createdOrderNo = null;

        // Defensive pre-clean so consecutive mvn test runs always test fresh evt-it-001 idempotency
        jdbcTemplate.update("DELETE FROM bf_pay_webhook_event WHERE event_id = ?", TEST_WEBHOOK_EVENT_ID);

        try {
            // 3.1 Create WECHAT_PAY order
            MvcResult orderRes = mockMvc.perform(post("/api/v1/plugins/pay/orders")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "channelCode", "WECHAT_PAY",
                                    "productTitle", "BootFather Pro 行业模板授权",
                                    "amountCents", 39900,
                                    "currency", "CNY",
                                    "orderType", "ONE_TIME",
                                    "remark", "Stage 8 支付集成测试"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.orderNo").isNotEmpty())
                    .andExpect(jsonPath("$.data.status").value("PENDING"))
                    .andExpect(jsonPath("$.data.checkoutUrl").isNotEmpty())
                    .andExpect(jsonPath("$.data.qrCodeContent").value(Matchers.startsWith("weixin://")))
                    .andReturn();

            createdOrderNo = objectMapper.readTree(orderRes.getResponse().getContentAsString())
                    .path("data").path("orderNo").asString();

            Map<String, Object> webhookPayloadMap = new LinkedHashMap<>();
            webhookPayloadMap.put("eventId", TEST_WEBHOOK_EVENT_ID);
            webhookPayloadMap.put("orderNo", createdOrderNo);
            webhookPayloadMap.put("channelTradeNo", "WX-TX-IT-001");
            String rawPayload = objectMapper.writeValueAsString(webhookPayloadMap);

            // 3.2 Invalid HMAC signature -> HTTP 400 rejected (unauthenticated public webhook path)
            mockMvc.perform(post("/api/v1/pay/webhooks/WECHAT_PAY")
                            .header("X-Pay-Signature", "invalid-forged-signature-0000")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(rawPayload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("B0100"));

            // 3.3 Valid HMAC-SHA256 signature -> marks order PAID
            String validSig = HmacSignatureSupport.computeHmacSha256Hex(rawPayload, payProperties.getWechatWebhookSecret());
            mockMvc.perform(post("/api/v1/pay/webhooks/WECHAT_PAY")
                            .header("X-Pay-Signature", validSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(rawPayload))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.eventId").value(TEST_WEBHOOK_EVENT_ID))
                    .andExpect(jsonPath("$.data.processed").value(true))
                    .andExpect(jsonPath("$.data.idempotentDuplicate").value(false))
                    .andExpect(jsonPath("$.data.orderStatus").value("PAID"));

            String orderStatusAfterPay = jdbcTemplate.queryForObject(
                    "SELECT status FROM bf_pay_order WHERE order_no = ?", String.class, createdOrderNo);
            assertThat(orderStatusAfterPay).isEqualTo("PAID");

            // 3.4 Replay exact same eventId = evt-it-001 -> idempotentDuplicate = true without double processing
            mockMvc.perform(post("/api/v1/pay/webhooks/WECHAT_PAY")
                            .header("X-Pay-Signature", validSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(rawPayload))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.eventId").value(TEST_WEBHOOK_EVENT_ID))
                    .andExpect(jsonPath("$.data.processed").value(false))
                    .andExpect(jsonPath("$.data.idempotentDuplicate").value(true))
                    .andExpect(jsonPath("$.data.orderStatus").value("PAID"));

            Integer webhookRowCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_pay_webhook_event WHERE event_id = ?",
                    Integer.class, TEST_WEBHOOK_EVENT_ID);
            assertThat(webhookRowCount).isEqualTo(1);

            // 3.5 Refund order -> REFUNDED
            mockMvc.perform(post("/api/v1/plugins/pay/orders/{orderNo}/refund", createdOrderNo)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("reason", "Stage 8 自动化测试原路退款"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.status").value("REFUNDED"))
                    .andExpect(jsonPath("$.data.amountCents").value(39900))
                    .andExpect(jsonPath("$.data.refundNo").value(Matchers.startsWith("WXRF-")));

            // 3.6 Reconcile summary reflects refunded totals and verified webhook count accurately
            mockMvc.perform(get("/api/v1/plugins/pay/reconcile/summary")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.totalOrders").value(Matchers.greaterThanOrEqualTo(1)))
                    .andExpect(jsonPath("$.data.refundedOrders").value(Matchers.greaterThanOrEqualTo(1)))
                    .andExpect(jsonPath("$.data.refundedAmountCents").value(Matchers.greaterThanOrEqualTo(39900)))
                    .andExpect(jsonPath("$.data.verifiedWebhookEvents").value(Matchers.greaterThanOrEqualTo(1)))
                    .andExpect(jsonPath("$.data.byChannel[?(@.channelCode=='WECHAT_PAY')].refundedAmountCents")
                            .value(Matchers.hasItem(Matchers.greaterThanOrEqualTo(39900))));
        } finally {
            jdbcTemplate.update("DELETE FROM bf_pay_webhook_event WHERE event_id = ?", TEST_WEBHOOK_EVENT_ID);
            if (createdOrderNo != null) {
                jdbcTemplate.update("DELETE FROM bf_pay_order WHERE order_no = ?", createdOrderNo);
            }
        }
    }

    @Test
    @DisplayName("4. Social SSO & Enterprise Bot: providers, WECOM authorize-url, callback-simulate & mock:// bot notify")
    void socialSsoAndEnterpriseBotEndpoints() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        Long bindingId = null;

        try {
            mockMvc.perform(get("/api/v1/plugins/social/providers")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.length()").value(4));

            mockMvc.perform(post("/api/v1/plugins/social/bindings/authorize-url")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "providerCode", "WECOM",
                                    "state", "it_wecom_state_01"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.providerCode").value("WECOM"))
                    .andExpect(jsonPath("$.data.state").value("it_wecom_state_01"))
                    .andExpect(jsonPath("$.data.authorizeUrl").value(Matchers.containsString("it_wecom_state_01")));

            MvcResult bindRes = mockMvc.perform(post("/api/v1/plugins/social/bindings/callback-simulate")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "providerCode", "WECOM",
                                    "authCode", "sim-wecom-code-01",
                                    "externalNickname", "企微联调账号",
                                    "botWebhookUrl", "mock://wecom.bot/stage8-test"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.providerCode").value("WECOM"))
                    .andExpect(jsonPath("$.data.status").value("BOUND"))
                    .andReturn();

            bindingId = objectMapper.readTree(bindRes.getResponse().getContentAsString())
                    .path("data").path("id").asLong();

            mockMvc.perform(post("/api/v1/plugins/social/bot/notify")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "channelCode", "WECOM",
                                    "webhookUrl", "mock://wecom.bot/stage8-test",
                                    "title", "BootFather Stage 8 运维通知",
                                    "markdownContent", "企微群机器人离线仿真通道验证通过"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.channelCode").value("WECOM"))
                    .andExpect(jsonPath("$.data.delivered").value(true))
                    .andExpect(jsonPath("$.data.simulated").value(true))
                    .andExpect(jsonPath("$.data.httpStatus").value(200));

            mockMvc.perform(delete("/api/v1/plugins/social/bindings/{id}", bindingId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk());
        } finally {
            if (bindingId != null) {
                jdbcTemplate.update("DELETE FROM bf_social_binding WHERE id = ?", bindingId);
            }
        }
    }

    @Test
    @DisplayName("5. Approval Workflow & AI HITL Bridge: AND_SIGN countersign + @Primary WorkflowHighRiskToolApprovalAdapter")
    void approvalWorkflowCountersignAndAiHitlBridge() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String staffToken = login("fin_staff", "Staff@2026!");
        Long countersignInstanceId = null;
        String hitlTicketNo = null;
        Long mcpEventLogId = null;

        try {
            // 5.1 Start expense-countersign (AND_SIGN with approvers [400, 401]) as normal employee (verifies RBAC 399)
            MvcResult startRes = mockMvc.perform(post("/api/v1/plugins/workflow/instances")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "processCode", "expense-countersign",
                                    "title", "Q4 云算力采购费用会签申请",
                                    "businessType", "EXPENSE",
                                    "businessPayloadJson", "{\"amountYuan\":48000,\"vendor\":\"BootFather Cloud\"}"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.status").value("PENDING"))
                    .andExpect(jsonPath("$.data.tasks.length()").value(2))
                    .andReturn();

            JsonNode instanceData = objectMapper.readTree(startRes.getResponse().getContentAsString()).path("data");
            countersignInstanceId = instanceData.path("id").asLong();
            long task1Id = instanceData.path("tasks").get(0).path("id").asLong();
            long task2Id = instanceData.path("tasks").get(1).path("id").asLong();

            // Approve first countersign task -> instance MUST remain PENDING
            mockMvc.perform(post("/api/v1/plugins/workflow/tasks/{taskId}/approve", task1Id)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("comment", "第一位会签审批人同意"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.status").value("PENDING"));

            // Approve second countersign task -> instance transitions to APPROVED
            mockMvc.perform(post("/api/v1/plugins/workflow/tasks/{taskId}/approve", task2Id)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("comment", "第二位会签审批人同意，流程办结"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.status").value("APPROVED"))
                    .andExpect(jsonPath("$.data.completedAt").isNotEmpty());

            // 5.2 Verify WorkflowHighRiskToolApprovalAdapter is active as @Primary HighRiskToolApprovalSeam
            assertThat(highRiskToolApprovalSeam).isInstanceOf(WorkflowHighRiskToolApprovalAdapter.class);

            McpToolDescriptor highRiskDesc = new McpToolDescriptor(
                    "platform.system.reset_cache", "重置缓存", "infra:param:write",
                    "HIGH", true, "LOCAL", Map.of());
            AuthSubject nonAdmin = new AuthSubject(
                    401L, "eng_lead", "研发工程主管", 0L, 101L,
                    Set.of(101L), List.of("DEPT_MANAGER"), List.of("infra:param:write"),
                    DataScopeLevel.DEPT_AND_CHILDREN, "WEB");
            assertThat(highRiskToolApprovalSeam.requiresExternalApproval(highRiskDesc, nonAdmin, Map.of("namespace", "auth")))
                    .isTrue();

            // Platform SUPER_ADMIN break-glass executes high-risk tool cleanly WITHOUT spawning orphan PENDING ticket
            MvcResult mcpInvokeRes = mockMvc.perform(post("/api/v1/ai/mcp/tools/platform.system.reset_cache/invoke")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "arguments", Map.of("namespace", "stage8-hitl-check")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.approvalTicketId").value(""))
                    .andReturn();

            JsonNode mcpData = objectMapper.readTree(mcpInvokeRes.getResponse().getContentAsString()).path("data");
            mcpEventLogId = mcpData.path("eventLogId").asLong();

            // Non-admin requires external HITL approval -> creates real bf_wf_instance with businessType=MCP_HIGH_RISK_TOOL
            hitlTicketNo = highRiskToolApprovalSeam.submitApprovalTicket(
                    highRiskDesc, nonAdmin, Map.of("namespace", "stage8-hitl-check"));
            assertThat(hitlTicketNo).startsWith("WF-");

            Integer hitlRowCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_wf_instance WHERE instance_no = ? "
                            + "AND process_code = 'mcp-high-risk-approval' AND business_type = 'MCP_HIGH_RISK_TOOL'",
                    Integer.class, hitlTicketNo);
            assertThat(hitlRowCount).isEqualTo(1);

            mockMvc.perform(get("/api/v1/plugins/workflow/instances")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .param("businessType", "MCP_HIGH_RISK_TOOL"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[?(@.instanceNo=='" + hitlTicketNo + "')].businessType")
                            .value(Matchers.contains("MCP_HIGH_RISK_TOOL")));
        } finally {
            if (countersignInstanceId != null) {
                jdbcTemplate.update("DELETE FROM bf_wf_task WHERE instance_id = ?", countersignInstanceId);
                jdbcTemplate.update("DELETE FROM bf_wf_instance WHERE id = ?", countersignInstanceId);
            }
            if (hitlTicketNo != null) {
                Long hitlId = jdbcTemplate.queryForObject(
                        "SELECT id FROM bf_wf_instance WHERE instance_no = ?", Long.class, hitlTicketNo);
                if (hitlId != null) {
                    jdbcTemplate.update("DELETE FROM bf_wf_task WHERE instance_id = ?", hitlId);
                    jdbcTemplate.update("DELETE FROM bf_wf_instance WHERE id = ?", hitlId);
                }
            }
            if (mcpEventLogId != null) {
                jdbcTemplate.update("DELETE FROM bf_ai_event_log WHERE id = ?", mcpEventLogId);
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
}
