package com.bootfather.server;

import com.bootfather.core.framework.config.BrandProperties;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 6 双向受控 MCP 引擎、最大步数熔断与 Spring AI Alibaba Graph Checkpoint 恢复端到端集成测试。
 */
@SpringBootTest(properties = "bootfather.security.outbound.allowed-hosts=localhost,127.0.0.1")
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
class McpAndAgentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BrandProperties brandProperties;

    private WireMockServer wireMock;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterEach
    void tearDown() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @Test
    @DisplayName("Stage 6 E2E: Authenticated MCP Server RBAC, Agent step circuit-breaker AI0201, Remote MCP, and Graph Checkpoint Resume")
    void mcpAndAgentWorkflowFullLifecycle() throws Exception {
        String adminToken = login("admin", "Admin@2026!");
        String staffToken = login("fin_staff", "Staff@2026!");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String llmProviderCode = "wm-mcp-llm-" + suffix;
        String remoteServerCode = "wm-remote-mcp-" + suffix;

        Long llmProviderId = null;
        Long remoteServerId = null;
        String workflowRunId = null;

        try {
            // 1. Anonymous POST /api/v1/mcp/rpc -> HTTP 401 rejected
            mockMvc.perform(post("/api/v1/mcp/rpc")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "jsonrpc", "2.0",
                                    "id", "anon-1",
                                    "method", "tools/list",
                                    "params", Map.of()
                            ))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("A0100"));

            // 2. admin JSON-RPC initialize, tools/list, and tools/call on platform.health.summary -> 200 + event log
            mockMvc.perform(post("/api/v1/mcp/rpc")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "jsonrpc", "2.0",
                                    "id", "init-1",
                                    "method", "initialize",
                                    "params", Map.of()
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                    .andExpect(jsonPath("$.id").value("init-1"))
                    .andExpect(jsonPath("$.result.serverInfo.name").value(brandProperties.getName() + " MCP Server"));

            mockMvc.perform(post("/api/v1/mcp/rpc")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "jsonrpc", "2.0",
                                    "id", "list-1",
                                    "method", "tools/list",
                                    "params", Map.of()
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.tools.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(4)));

            MvcResult rpcCallRes = mockMvc.perform(post("/api/v1/mcp/rpc")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "jsonrpc", "2.0",
                                    "id", "call-1",
                                    "method", "tools/call",
                                    "params", Map.of(
                                            "name", "platform.health.summary",
                                            "arguments", Map.of()
                                    )
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.isError").value(false))
                    .andExpect(jsonPath("$.result.structuredContent.brandName").value(brandProperties.getName()))
                    .andExpect(jsonPath("$.result.structuredContent.databaseVendor").value("MYSQL"))
                    .andReturn();
            long healthEventLogId = objectMapper.readTree(rpcCallRes.getResponse().getContentAsString())
                    .path("result").path("eventLogId").asLong();
            Integer healthEventExists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_ai_event_log WHERE id = ? AND provider_code = 'MCP_LOCAL' "
                            + "AND model_name = 'platform.health.summary' AND status = 'SUCCESS'",
                    Integer.class, healthEventLogId);
            assertThat(healthEventExists).isEqualTo(1);

            // 3. fin_staff invoking privileged platform.system.reset_cache -> HTTP 403 A0101 via BOTH RPC and REST + audit logged
            Integer blockedBefore = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_ai_event_log WHERE username = 'fin_staff' "
                            + "AND model_name = 'platform.system.reset_cache' AND status = 'BLOCKED'",
                    Integer.class);

            mockMvc.perform(post("/api/v1/mcp/rpc")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "jsonrpc", "2.0",
                                    "id", "deny-rpc-1",
                                    "method", "tools/call",
                                    "params", Map.of(
                                            "name", "platform.system.reset_cache",
                                            "arguments", Map.of("namespace", "auth")
                                    )
                            ))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("A0101"));

            mockMvc.perform(post("/api/v1/ai/mcp/tools/platform.system.reset_cache/invoke")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "arguments", Map.of("namespace", "auth")
                            ))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("A0101"));

            Integer blockedAfter = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_ai_event_log WHERE username = 'fin_staff' "
                            + "AND model_name = 'platform.system.reset_cache' AND status = 'BLOCKED'",
                    Integer.class);
            assertThat(blockedAfter).isEqualTo((blockedBefore == null ? 0 : blockedBefore) + 2);

            // Verify fin_staff tool listing accurately marks authorized=false on high-risk tool
            mockMvc.perform(get("/api/v1/ai/mcp/tools")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[?(@.name=='platform.system.reset_cache')].authorized")
                            .value(org.hamcrest.Matchers.contains(false)))
                    .andExpect(jsonPath("$.data[?(@.name=='platform.health.summary')].authorized")
                            .value(org.hamcrest.Matchers.contains(true)));

            // 4. Register WireMock LLM provider for controlled Agent Loop & Circuit-Breaker tests
            MvcResult providerRes = mockMvc.perform(post("/api/v1/ai/providers")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "providerCode", llmProviderCode,
                                    "providerName", "WireMock MCP Agent LLM",
                                    "providerType", "OPENAI_COMPATIBLE",
                                    "baseUrl", wireMock.baseUrl() + "/v1",
                                    "apiKey", "sk-wiremock-mcp-agent-1234",
                                    "defaultModel", "gpt-4o-mini",
                                    "priority", 3,
                                    "enabled", true,
                                    "timeoutSeconds", 15
                            ))))
                    .andExpect(status().isOk())
                    .andReturn();
            llmProviderId = readDataId(providerRes);

            // 4a. Agent loop calling platform.health.summary once then answering -> stepsExecuted = 1
            wireMock.stubFor(WireMock.post(urlEqualTo("/v1/chat/completions"))
                    .inScenario("agent-one-step")
                    .whenScenarioStateIs(Scenario.STARTED)
                    .willSetStateTo("after-tool")
                    .willReturn(openAiChatResponse("TOOL_CALL: platform.health.summary {}")));

            wireMock.stubFor(WireMock.post(urlEqualTo("/v1/chat/completions"))
                    .inScenario("agent-one-step")
                    .whenScenarioStateIs("after-tool")
                    .willReturn(openAiChatResponse("平台运行健康，当前数据库方言为 MYSQL，品牌为 BootFather。")));

            mockMvc.perform(post("/api/v1/ai/mcp/agent-run")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "prompt", "请检查平台当前健康状态并总结",
                                    "providerCode", llmProviderCode,
                                    "maxSteps", 5
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.stepsExecuted").value(1))
                    .andExpect(jsonPath("$.data.traces.length()").value(1))
                    .andExpect(jsonPath("$.data.traces[0].toolName").value("platform.health.summary"))
                    .andExpect(jsonPath("$.data.finalAnswer").value(
                            org.hamcrest.Matchers.containsString("MYSQL")));

            // 4b. Agent loop infinitely emitting TOOL_CALL: platform.loop.probe {"step":1} with maxSteps = 3 -> HTTP 400 AI0201
            wireMock.resetMappings();
            wireMock.stubFor(WireMock.post(urlEqualTo("/v1/chat/completions"))
                    .willReturn(openAiChatResponse("TOOL_CALL: platform.loop.probe {\"step\":1}")));

            mockMvc.perform(post("/api/v1/ai/mcp/agent-run")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "prompt", "测试无限工具循环熔断",
                                    "providerCode", llmProviderCode,
                                    "maxSteps", 3
                            ))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI0201"));

            Integer breakerLogged = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bf_ai_event_log WHERE provider_code = 'MCP_AGENT' "
                            + "AND guard_summary LIKE 'CIRCUIT_BREAKER%' AND status = 'BLOCKED'",
                    Integer.class);
            assertThat(breakerLogged).isGreaterThanOrEqualTo(1);

            // 5. External Remote MCP Server registered pointing to WireMock -> discoverRemoteTools & invokeRemoteTool succeed
            wireMock.stubFor(WireMock.post(urlEqualTo("/ext-mcp/rpc"))
                    .withHeader("X-Mcp-Token", equalTo("secret-remote-mcp-token-7788"))
                    .withRequestBody(containing("\"tools/list\""))
                    .willReturn(aResponse()
                            .withStatus(200)
                            .withHeader("Content-Type", "application/json")
                            .withBody("""
                                    {
                                      "jsonrpc": "2.0",
                                      "id": "r1",
                                      "result": {
                                        "tools": [
                                          {
                                            "name": "crm.ticket.lookup",
                                            "description": "查询外部 CRM 工单状态",
                                            "inputSchema": { "type": "object" }
                                          }
                                        ]
                                      }
                                    }
                                    """)));

            wireMock.stubFor(WireMock.post(urlEqualTo("/ext-mcp/rpc"))
                    .withHeader("X-Mcp-Token", equalTo("secret-remote-mcp-token-7788"))
                    .withRequestBody(containing("\"tools/call\""))
                    .willReturn(aResponse()
                            .withStatus(200)
                            .withHeader("Content-Type", "application/json")
                            .withBody("""
                                    {
                                      "jsonrpc": "2.0",
                                      "id": "r2",
                                      "result": {
                                        "ticketId": "INC-2026-009",
                                        "status": "OPEN",
                                        "severity": "HIGH"
                                      }
                                    }
                                    """)));

            MvcResult serverRes = mockMvc.perform(post("/api/v1/ai/mcp/servers")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "serverCode", remoteServerCode,
                                    "serverName", "WireMock 外部工单 MCP",
                                    "endpointUrl", wireMock.baseUrl() + "/ext-mcp/rpc",
                                    "transportType", "HTTP_JSONRPC",
                                    "authHeader", "X-Mcp-Token: secret-remote-mcp-token-7788",
                                    "enabled", true,
                                    "timeoutSeconds", 15,
                                    "maxSteps", 5
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.serverCode").value(remoteServerCode))
                    .andExpect(jsonPath("$.data.hasAuthHeader").value(true))
                    .andReturn();
            remoteServerId = readDataId(serverRes);

            // Verify SM4 encryption in DB (never raw token)
            String encryptedAuth = jdbcTemplate.queryForObject(
                    "SELECT auth_header_encrypted FROM bf_ai_mcp_server WHERE id = ?", String.class, remoteServerId);
            assertThat(encryptedAuth).isNotBlank().doesNotContain("secret-remote-mcp-token-7788");

            mockMvc.perform(get("/api/v1/ai/mcp/servers/{id}/tools", remoteServerId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].name").value("crm.ticket.lookup"))
                    .andExpect(jsonPath("$.data[0].source").value("REMOTE:" + remoteServerCode));

            mockMvc.perform(post("/api/v1/ai/mcp/servers/{id}/invoke", remoteServerId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "toolName", "crm.ticket.lookup",
                                    "arguments", Map.of("ticketId", "INC-2026-009")
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.toolName").value("crm.ticket.lookup"))
                    .andExpect(jsonPath("$.data.output.ticketId").value("INC-2026-009"))
                    .andExpect(jsonPath("$.data.eventLogId").value(Matchers.matchesPattern("^\\d{18,20}$")));

            // 6. Spring AI Alibaba Graph Workflow: start enterprise-incident-triage (8001) -> pause -> resume -> COMPLETED
            wireMock.resetMappings();
            wireMock.stubFor(WireMock.post(urlEqualTo("/v1/chat/completions"))
                    .willReturn(openAiChatResponse("综合研判结论：已完成护栏脱敏、知识检索与人工审批，建议立即执行隔离处置。")));

            MvcResult startRunRes = mockMvc.perform(post("/api/v1/ai/workflows/{id}/runs", 8001L)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "inputPrompt", "生产核心网关出现异常流量，联系人手机号13900139000，请研判处置方案",
                                    "providerCode", llmProviderCode,
                                    "autoApprove", false
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.status").value("PAUSED_CHECKPOINT"))
                    .andExpect(jsonPath("$.data.currentNodeId").value("human_review_gate"))
                    .andExpect(jsonPath("$.data.engineName").value("SPRING_AI_ALIBABA_GRAPH"))
                    .andExpect(jsonPath("$.data.stepsExecuted").value(2))
                    .andReturn();

            JsonNode startData = objectMapper.readTree(startRunRes.getResponse().getContentAsString()).path("data");
            workflowRunId = startData.path("runId").asString();
            assertThat(workflowRunId).startsWith("run-");

            // Checkpoints persisted in bf_ai_workflow_checkpoint (guard_check COMPLETED, rag_enrich COMPLETED, human_review_gate PAUSED)
            mockMvc.perform(get("/api/v1/ai/workflows/runs/{runId}/checkpoints", workflowRunId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(3))
                    .andExpect(jsonPath("$.data[0].nodeId").value("guard_check"))
                    .andExpect(jsonPath("$.data[0].checkpointStatus").value("COMPLETED"))
                    .andExpect(jsonPath("$.data[1].nodeId").value("rag_enrich"))
                    .andExpect(jsonPath("$.data[1].checkpointStatus").value("COMPLETED"))
                    .andExpect(jsonPath("$.data[2].nodeId").value("human_review_gate"))
                    .andExpect(jsonPath("$.data[2].checkpointStatus").value("PAUSED_CHECKPOINT"));

            // Resume paused workflow run -> completes WITHOUT re-executing guard_check or rag_enrich!
            MvcResult resumeRes = mockMvc.perform(post("/api/v1/ai/workflows/runs/{runId}/resume", workflowRunId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "approved", true,
                                    "approvalComment", "安全团队复核通过，批准生成最终研判报告",
                                    "additionalInput", "请优先保障财务业务连续性"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("0"))
                    .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.data.currentNodeId").value("final_report"))
                    .andExpect(jsonPath("$.data.engineName").value("SPRING_AI_ALIBABA_GRAPH"))
                    .andExpect(jsonPath("$.data.stepsExecuted").value(4))
                    .andExpect(jsonPath("$.data.outputSummary").value(
                            org.hamcrest.Matchers.containsString("综合研判结论")))
                    .andReturn();

            JsonNode resumeData = objectMapper.readTree(resumeRes.getResponse().getContentAsString()).path("data");
            List<String> executedOrder = new ArrayList<>();
            resumeData.path("state").path("executedOrder").forEach(n -> executedOrder.add(n.asString()));
            assertThat(executedOrder).containsExactly(
                    "guard_check", "rag_enrich", "human_review_gate", "final_report");
            assertThat(resumeData.path("state").path("sanitizedPrompt").asString())
                    .contains("[REDACTED_PHONE]")
                    .doesNotContain("13900139000");

            // Clean delete remote server via REST API
            mockMvc.perform(delete("/api/v1/ai/mcp/servers/{id}", remoteServerId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andExpect(status().isOk());
        } finally {
            if (workflowRunId != null) {
                jdbcTemplate.update("DELETE FROM bf_ai_workflow_checkpoint WHERE run_id = ?", workflowRunId);
                jdbcTemplate.update("DELETE FROM bf_ai_workflow_run WHERE run_id = ?", workflowRunId);
            }
            if (remoteServerId != null) {
                jdbcTemplate.update("DELETE FROM bf_ai_mcp_server WHERE id = ?", remoteServerId);
            }
            if (llmProviderId != null) {
                jdbcTemplate.update("DELETE FROM bf_ai_provider WHERE id = ?", llmProviderId);
            }
            jdbcTemplate.update("DELETE FROM bf_ai_event_log WHERE provider_code IN (?, ?, 'MCP_LOCAL', 'MCP_AGENT')",
                    llmProviderCode, "MCP_REMOTE:" + remoteServerCode);
            jdbcTemplate.update("DELETE FROM bf_ai_usage_ledger WHERE provider_code = ?", llmProviderCode);
        }
    }

    private com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder openAiChatResponse(String content) {
        String escaped = objectMapper.writeValueAsString(content);
        String body = """
                {
                  "id": "chatcmpl-stage6",
                  "object": "chat.completion",
                  "created": 1735689600,
                  "model": "gpt-4o-mini",
                  "choices": [
                    {
                      "index": 0,
                      "message": {
                        "role": "assistant",
                        "content": %s
                      },
                      "finish_reason": "stop"
                    }
                  ],
                  "usage": {
                    "prompt_tokens": 18,
                    "completion_tokens": 12,
                    "total_tokens": 30
                  }
                }
                """.formatted(escaped);
        return aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(body);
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
