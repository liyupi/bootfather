package com.bootfather.module.aibridge;

import com.bootfather.core.ai.domain.AiEventLogEntity;
import com.bootfather.core.ai.guard.PiiRedactionGuard;
import com.bootfather.core.ai.mapper.AiEventLogMapper;
import com.bootfather.core.auth.crypto.SmCryptoToolkit;
import com.bootfather.core.auth.security.SecurityBaselineProperties;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.security.OutboundUrlGuard;
import com.bootfather.module.aibridge.config.AiBridgePluginProperties;
import com.bootfather.module.aibridge.domain.BridgeConnectorEntity;
import com.bootfather.module.aibridge.mapper.BridgeConnectorMapper;
import com.bootfather.module.aibridge.provider.BailianAppBridgeProvider;
import com.bootfather.module.aibridge.provider.DifyWorkflowBridgeProvider;
import com.bootfather.module.aibridge.provider.RagFlowBridgeProvider;
import com.bootfather.module.aibridge.seam.BridgeConnectorConfig;
import com.bootfather.module.aibridge.seam.BridgeInvokeResult;
import com.bootfather.module.aibridge.service.AiBridgeService;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Stage 8 AI Bridge 插件 WireMock 协议与前置 PII 脱敏闭环单元测试。
 */
class AiBridgeWireMockTest {

    private WireMockServer wireMock;
    private ObjectMapper objectMapper;
    private DifyWorkflowBridgeProvider difyProvider;
    private RagFlowBridgeProvider ragFlowProvider;
    private BailianAppBridgeProvider bailianProvider;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
        objectMapper = new ObjectMapper();
        OutboundUrlGuard testGuard = OutboundUrlGuard.allowLoopbackForTests();
        difyProvider = new DifyWorkflowBridgeProvider(objectMapper, testGuard);
        ragFlowProvider = new RagFlowBridgeProvider(objectMapper, testGuard);
        bailianProvider = new BailianAppBridgeProvider(objectMapper, testGuard);
    }

    @AfterEach
    void tearDown() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @Test
    @DisplayName("Dify, RAGFlow, and Bailian providers invoke exact HTTP contracts against local WireMock")
    void allThreeExternalAdaptersWorkAgainstWireMock() {
        wireMock.stubFor(WireMock.post(urlEqualTo("/workflows/run"))
                .withHeader("Authorization", equalTo("Bearer app-dify-secret-1234"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "workflow_run_id": "wf-run-9001",
                                  "data": {
                                    "status": "succeeded",
                                    "outputs": {
                                      "text": "Dify 审批摘要生成完毕"
                                    }
                                  }
                                }
                                """)));

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/retrieval"))
                .withHeader("Authorization", equalTo("Bearer ragflow-secret-5678"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "code": 0,
                                  "request_id": "rf-req-7788",
                                  "data": {
                                    "total": 1,
                                    "chunks": [
                                      {
                                        "content": "差旅报销标准：一线城市住宿上限 650 元/晚。",
                                        "document_keyword": "finance-travel-2026.pdf",
                                        "similarity": 0.96
                                      }
                                    ]
                                  }
                                }
                                """)));

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/apps/app-bailian-001/completion"))
                .withHeader("Authorization", equalTo("Bearer sk-bailian-9999"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "request_id": "bl-req-3344",
                                  "output": {
                                    "text": "百炼智能体已汇总本季度合同风险项。",
                                    "finish_reason": "stop"
                                  }
                                }
                                """)));

        BridgeConnectorConfig difyCfg = new BridgeConnectorConfig(
                1L, "dify-wf", "Dify 工作流", "DIFY_WORKFLOW",
                wireMock.baseUrl(), "app-dify-secret-1234", "", 15);
        BridgeInvokeResult difyRes = difyProvider.invoke(difyCfg, "生成立项摘要", Map.of("dept", "RD"));
        assertThat(difyRes.outputText()).isEqualTo("Dify 审批摘要生成完毕");
        assertThat(difyRes.externalRunId()).isEqualTo("wf-run-9001");
        assertThat(difyRes.simulated()).isFalse();

        BridgeConnectorConfig ragCfg = new BridgeConnectorConfig(
                2L, "ragflow-kb", "RAGFlow 检索", "RAGFLOW_RETRIEVER",
                wireMock.baseUrl(), "ragflow-secret-5678", "ds-finance-01", 15);
        BridgeInvokeResult ragRes = ragFlowProvider.invoke(ragCfg, "一线城市差旅标准", Map.of("top_k", 3));
        assertThat(ragRes.outputText()).contains("finance-travel-2026.pdf").contains("650 元/晚");
        assertThat(ragRes.externalRunId()).isEqualTo("rf-req-7788");
        assertThat(ragRes.simulated()).isFalse();

        BridgeConnectorConfig bailianCfg = new BridgeConnectorConfig(
                3L, "bailian-legal", "阿里百炼法务助手", "BAILIAN_APP",
                wireMock.baseUrl(), "sk-bailian-9999", "app-bailian-001", 15);
        BridgeInvokeResult bailianRes = bailianProvider.invoke(bailianCfg, "审查供应商付款条款", Map.of("region", "CN"));
        assertThat(bailianRes.outputText()).isEqualTo("百炼智能体已汇总本季度合同风险项。");
        assertThat(bailianRes.externalRunId()).isEqualTo("bl-req-3344");
        assertThat(bailianRes.simulated()).isFalse();
    }

    @Test
    @DisplayName("AiBridgeService redacts PII from query and inputs BEFORE WireMock receives HTTP request and logs audit")
    void piiIsRedactedBeforeReachingExternalWireMockEndpoint() {
        wireMock.stubFor(WireMock.post(urlEqualTo("/workflows/run"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "workflow_run_id": "wf-pii-safe-01",
                                  "data": {
                                    "status": "succeeded",
                                    "outputs": { "text": "已安全处理脱敏工单" }
                                  }
                                }
                                """)));

        BridgeConnectorMapper connectorMapper = mock(BridgeConnectorMapper.class);
        AiEventLogMapper eventLogMapper = mock(AiEventLogMapper.class);
        SecurityBaselineProperties securityProps = new SecurityBaselineProperties();
        AiBridgePluginProperties pluginProps = new AiBridgePluginProperties();

        String rawKey = "app-dify-live-secret-4321";
        BridgeConnectorEntity entity = new BridgeConnectorEntity();
        entity.setId(101L);
        entity.setConnectorCode("dify-secure-wf");
        entity.setConnectorName("安全脱敏 Dify 工作流");
        entity.setPlatformType("DIFY_WORKFLOW");
        entity.setEndpointUrl(wireMock.baseUrl());
        entity.setApiKeyEncrypted(SmCryptoToolkit.sm4EncryptCbc(rawKey, securityProps.getFieldSm4Key()));
        entity.setEnabled(1);
        entity.setTimeoutSeconds(10);

        when(connectorMapper.selectById(101L)).thenReturn(entity);
        when(eventLogMapper.insert(any(AiEventLogEntity.class))).thenAnswer(inv -> {
            AiEventLogEntity logEntity = inv.getArgument(0);
            logEntity.setId(9001L);
            return 1;
        });

        AiBridgeService service = new AiBridgeService(
                connectorMapper,
                List.of(difyProvider, ragFlowProvider, bailianProvider),
                new PiiRedactionGuard(),
                eventLogMapper,
                securityProps,
                pluginProps,
                OutboundUrlGuard.allowLoopbackForTests()
        );

        String rawQuery = "客户张三手机13812345678，身份证110101199001011234，请跟进发票问题";
        Map<String, Object> rawInputs = Map.of("contactEmail", "alice.zhang@bootfather.com");

        AiBridgeService.BridgeInvokeResponse response = service.invokeConnector(
                101L, new AiBridgeService.BridgeInvokeCommand(rawQuery, rawInputs));

        assertThat(response.piiRedactedCount()).isEqualTo(3);
        assertThat(response.sanitizedQuery())
                .contains("[REDACTED_PHONE]")
                .contains("[REDACTED_IDCARD]")
                .doesNotContain("13812345678")
                .doesNotContain("110101199001011234");
        assertThat(response.eventLogId()).isEqualTo(9001L);
        assertThat(response.outputText()).isEqualTo("已安全处理脱敏工单");

        List<LoggedRequest> requests = wireMock.findAll(postRequestedFor(urlEqualTo("/workflows/run")));
        assertThat(requests).hasSize(1);
        String sentBody = requests.get(0).getBodyAsString();
        assertThat(sentBody)
                .contains("[REDACTED_PHONE]")
                .contains("[REDACTED_IDCARD]")
                .contains("[REDACTED_EMAIL]")
                .doesNotContain("13812345678")
                .doesNotContain("110101199001011234")
                .doesNotContain("alice.zhang@bootfather.com");

        ArgumentCaptor<AiEventLogEntity> eventCaptor = ArgumentCaptor.forClass(AiEventLogEntity.class);
        verify(eventLogMapper).insert(eventCaptor.capture());
        AiEventLogEntity logged = eventCaptor.getValue();
        assertThat(logged.getStatus()).isEqualTo("SUCCESS");
        assertThat(logged.getPiiRedactedCount()).isEqualTo(3);
        assertThat(logged.getProviderCode()).isEqualTo("bridge:dify-secure-wf");
        assertThat(logged.getSanitizedInput()).doesNotContain("13812345678").doesNotContain("110101199001011234");
    }

    @Test
    @DisplayName("All three providers support deterministic mock:// offline simulation without HTTP calls")
    void mockEndpointsWorkOfflineDeterministically() {
        BridgeConnectorConfig difyMock = new BridgeConnectorConfig(
                11L, "dify-offline", "Dify Mock", "DIFY_WORKFLOW", "mock://dify/local", "", "", 10);
        BridgeConnectorConfig ragMock = new BridgeConnectorConfig(
                12L, "rag-offline", "RAGFlow Mock", "RAGFLOW_RETRIEVER", "mock://ragflow/local", "", "ds-1", 10);
        BridgeConnectorConfig bailianMock = new BridgeConnectorConfig(
                13L, "bl-offline", "Bailian Mock", "BAILIAN_APP", "mock://bailian/local", "", "app-1", 10);

        assertThat(difyProvider.invoke(difyMock, "离线测试", Map.of()).simulated()).isTrue();
        assertThat(ragFlowProvider.invoke(ragMock, "离线检索", Map.of()).simulated()).isTrue();
        assertThat(bailianProvider.invoke(bailianMock, "离线百炼", Map.of()).simulated()).isTrue();
        assertThat(wireMock.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Dify provider auto-falls back from /workflows/run to /chat-messages blocking and Agent SSE streaming")
    void difyProviderSupportsChatBlockingAndAgentStreamingFallback() {
        wireMock.stubFor(WireMock.post(urlEqualTo("/workflows/run"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"not_workflow_app\",\"status\":400}")));

        wireMock.stubFor(WireMock.post(urlEqualTo("/chat-messages"))
                .withRequestBody(WireMock.containing("\"response_mode\":\"blocking\""))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"bad_request\",\"message\":\"Agent App only supports streaming response mode.\"}")));

        String agentSse = """
                data: {"event":"agent_thought","conversation_id":"conv-99","message_id":"msg-99","thought":"checking"}

                data: {"event":"agent_message","conversation_id":"conv-99","message_id":"msg-99","answer":"OK "}

                data: {"event":"agent_message","conversation_id":"conv-99","message_id":"msg-99","answer":"Agent!"}

                """;
        wireMock.stubFor(WireMock.post(urlEqualTo("/chat-messages"))
                .withRequestBody(WireMock.containing("\"response_mode\":\"streaming\""))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(agentSse)));

        BridgeConnectorConfig agentCfg = new BridgeConnectorConfig(
                19L, "dify-agent-live", "Dify Agent", "DIFY_WORKFLOW",
                wireMock.baseUrl(), "app-agent-key", "", 15);
        BridgeInvokeResult result = difyProvider.invoke(agentCfg, "hello agent", Map.of());
        assertThat(result.simulated()).isFalse();
        assertThat(result.outputText()).isEqualTo("OK Agent!");
        assertThat(result.externalRunId()).isEqualTo("msg-99");
    }

    @Test
    @DisplayName("Dify SSE extracts message_end usage metadata, forwards conversation_id, and surfaces event:error")
    void difyOfficialDocsMetadataConversationIdAndErrorHandling() {
        String sseWithMetadata = """
                event: ping

                data: {"event":"agent_message","conversation_id":"conv-cont-1","message_id":"msg-meta-1","answer":"已检索制度"}

                data: {"event":"message_end","conversation_id":"conv-cont-1","message_id":"msg-meta-1","metadata":{"usage":{"prompt_tokens":12,"completion_tokens":8,"total_tokens":20}}}

                """;
        wireMock.stubFor(WireMock.post(urlEqualTo("/chat-messages"))
                .withRequestBody(WireMock.containing("\"conversation_id\":\"conv-cont-1\""))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(sseWithMetadata)));

        BridgeConnectorConfig agentCfg = new BridgeConnectorConfig(
                20L, "dify-agent-meta", "Dify Agent Meta", "DIFY_WORKFLOW",
                wireMock.baseUrl(), "app-agent-key", "agent:demo", 15);
        BridgeInvokeResult res = difyProvider.invoke(
                agentCfg, "继续查询", Map.of("conversation_id", "conv-cont-1"));
        assertThat(res.outputText()).isEqualTo("已检索制度");
        assertThat(res.rawOutputs()).containsKey("usage");

        String sseWithError = """
                data: {"event":"error","code":"invalid_param","message":"mock upstream failure"}
                """;
        wireMock.stubFor(WireMock.post(urlEqualTo("/chat-messages"))
                .withRequestBody(WireMock.containing("trigger-error"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(sseWithError)));

        assertThatThrownBy(() -> difyProvider.invoke(agentCfg, "trigger-error", Map.of()))
                .hasMessageContaining("mock upstream failure");
    }

    @Test
    @DisplayName("Bailian Managed Agent orchestrates environments, session, events, SSE cutoff, and archive")
    void bailianManagedAgentOrchestratesFullOfficialAgentStudioFlow() {
        wireMock.stubFor(WireMock.get(urlEqualTo("/api/v1/agentstudio/environments"))
                .withHeader("Authorization", equalTo("Bearer sk-ws-test"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"data\":[{\"id\":\"env_test_01\",\"archived_at\":null}]}")));

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/agentstudio/sessions"))
                .withRequestBody(WireMock.containing("\"agent\":\"agent_demo_001\""))
                .withRequestBody(WireMock.containing("\"environment_id\":\"env_test_01\""))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"sesn_test_01\",\"status\":\"idle\"}")));

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/agentstudio/sessions/sesn_test_01/events"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"request_id\":\"req-ma-01\",\"data\":[{\"id\":\"sevt_user_1\"}]}")));

        String managedAgentSse = """
                :connected

                id:1
                event:message
                data:{"type":"reasoning","role":"assistant","content":[{"type":"text","text":"直接回答即可"}]}

                id:2
                event:message
                data:{"id":"msg_ma_01","type":"message","role":"assistant","content":[{"type":"text","text":"百炼托管智能体 WireMock 连通成功"}]}

                id:3
                event:message
                data:{"type":"session_status","content":[{"type":"data","data":{"session_status":"idle","stop_reason":{"type":"end_turn"},"turn_usage":{"steps":1}}}]}

                """;
        wireMock.stubFor(WireMock.get(urlEqualTo("/api/v1/agentstudio/sessions/sesn_test_01/events/stream"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "text/event-stream;charset=UTF-8")
                        .withBody(managedAgentSse)));

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/agentstudio/sessions/sesn_test_01/archive"))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"sesn_test_01\",\"archived_at\":\"2026-12-04T09:00:00Z\"}")));

        BridgeConnectorConfig maCfg = new BridgeConnectorConfig(
                21L, "bailian-ma-live", "百炼托管智能体", "BAILIAN_APP",
                wireMock.baseUrl() + "/api/v1/agentstudio", "sk-ws-test", "agent_demo_001", 15);
        BridgeInvokeResult res = bailianProvider.invoke(maCfg, "验证托管智能体", Map.of());

        assertThat(res.simulated()).isFalse();
        assertThat(res.outputText()).isEqualTo("百炼托管智能体 WireMock 连通成功");
        assertThat(res.externalRunId()).isEqualTo("msg_ma_01");
        assertThat(res.rawOutputs())
                .containsEntry("mode", "bailian_managed_agent")
                .containsEntry("session_id", "sesn_test_01")
                .containsEntry("stop_reason", "end_turn");
        assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/api/v1/agentstudio/sessions/sesn_test_01/archive"))))
                .hasSize(1);
    }

    @Test
    @DisplayName("RAGFlow provider enforces code==0 check, maps page_size/top_k pool, and supports chat: assistant mode")
    void ragFlowOfficialProtocolChecksErrorCodePageSizeAndChatAssistant() {
        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/retrieval"))
                .withRequestBody(WireMock.containing("\"page_size\":4"))
                .withRequestBody(WireMock.containing("\"top_k\":1024"))
                .withRequestBody(WireMock.containing("\"similarity_threshold\":0.25"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "code": 0,
                                  "data": {
                                    "total": 1,
                                    "chunks": [
                                      {
                                        "content": "信创环境支持达梦 DM8 与人大金仓 KingbaseES。",
                                        "document_name": "xinchuang-guide.md",
                                        "similarity": 0.91
                                      }
                                    ]
                                  }
                                }
                                """)));

        BridgeConnectorConfig retrievalCfg = new BridgeConnectorConfig(
                31L, "ragflow-hybrid", "RAGFlow 混合检索", "RAGFLOW_RETRIEVER",
                wireMock.baseUrl(), "ragflow-key", "ds-xc-01", 15);
        BridgeInvokeResult retRes = ragFlowProvider.invoke(
                retrievalCfg,
                "支持哪些信创数据库",
                Map.of("top_k", 4, "similarity_threshold", 0.25));
        assertThat(retRes.outputText())
                .contains("xinchuang-guide.md")
                .contains("[sim=0.91]")
                .contains("KingbaseES");

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/retrieval"))
                .withRequestBody(WireMock.containing("invalid-ds"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":102,\"message\":\"You don't own the dataset invalid-ds.\"}")));

        BridgeConnectorConfig badCfg = new BridgeConnectorConfig(
                32L, "ragflow-err", "RAGFlow 错误校验", "RAGFLOW_RETRIEVER",
                wireMock.baseUrl(), "ragflow-key", "invalid-ds", 15);
        assertThatThrownBy(() -> ragFlowProvider.invoke(badCfg, "测试不存在的知识库", Map.of()))
                .hasMessageContaining("code=102")
                .hasMessageContaining("invalid-ds");

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/chats/chat-007/completions"))
                .withRequestBody(WireMock.containing("\"stream\":false"))
                .withRequestBody(WireMock.containing("\"session_id\":\"sess-01\""))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "code": 0,
                                  "data": {
                                    "id": "rf-msg-007",
                                    "session_id": "sess-01",
                                    "answer": "RAGFlow 助手已按企业文档作答。"
                                  }
                                }
                                """)));

        BridgeConnectorConfig chatCfg = new BridgeConnectorConfig(
                33L, "ragflow-chat", "RAGFlow 对话助手", "RAGFLOW_RETRIEVER",
                wireMock.baseUrl(), "ragflow-key", "chat:chat-007", 15);
        BridgeInvokeResult chatRes = ragFlowProvider.invoke(
                chatCfg, "帮我总结报销规则", Map.of("session_id", "sess-01"));
        assertThat(chatRes.outputText()).isEqualTo("RAGFlow 助手已按企业文档作答。");
        assertThat(chatRes.externalRunId()).isEqualTo("rf-msg-007");

        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/chats/chat-008/sessions"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":0,\"data\":{\"id\":\"auto-sess-08\"}}")));
        wireMock.stubFor(WireMock.post(urlEqualTo("/api/v1/chats/chat-008/completions"))
                .withRequestBody(WireMock.containing("\"session_id\":\"auto-sess-08\""))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":0,\"data\":{\"id\":\"rf-msg-008\",\"answer\":\"自动建会话回答成功\"}}")));

        BridgeConnectorConfig autoSessCfg = new BridgeConnectorConfig(
                34L, "ragflow-chat-auto", "RAGFlow 自动建会话", "RAGFLOW_RETRIEVER",
                wireMock.baseUrl(), "ragflow-key", "chat:chat-008", 15);
        BridgeInvokeResult autoRes = ragFlowProvider.invoke(autoSessCfg, "首次提问", Map.of());
        assertThat(autoRes.outputText()).isEqualTo("自动建会话回答成功");
        assertThat(autoRes.rawOutputs()).containsEntry("session_id", "auto-sess-08");
    }

    @Test
    @DisplayName("P0-5 & P1-8: Strict OutboundUrlGuard blocks SSRF on create/invoke and view exposes piiMaskingEnabled=true")
    void strictOutboundGuardBlocksSsrfAndViewIncludesPiiMaskingEnabled() {
        BridgeConnectorMapper connectorMapper = mock(BridgeConnectorMapper.class);
        AiEventLogMapper eventLogMapper = mock(AiEventLogMapper.class);
        SecurityBaselineProperties securityProps = new SecurityBaselineProperties();
        AiBridgePluginProperties pluginProps = new AiBridgePluginProperties();
        when(connectorMapper.selectCount(any())).thenReturn(0L);

        DifyWorkflowBridgeProvider strictDify = new DifyWorkflowBridgeProvider(objectMapper);
        AiBridgeService strictService = new AiBridgeService(
                connectorMapper,
                List.of(strictDify),
                new PiiRedactionGuard(),
                eventLogMapper,
                securityProps,
                pluginProps
        );

        // Cloud metadata & loopback URLs MUST be blocked at save time
        assertThatThrownBy(() -> strictService.createConnector(new AiBridgeService.SaveConnectorCommand(
                "ssrf-meta", "SSRF Meta", "DIFY_WORKFLOW",
                "http://169.254.169.254/latest/meta-data", "key", "", true, 10, "", true)))
                .isInstanceOf(BootFatherException.class);
        assertThatThrownBy(() -> strictService.createConnector(new AiBridgeService.SaveConnectorCommand(
                "ssrf-local", "SSRF Local", "DIFY_WORKFLOW",
                "http://127.0.0.1:8080/internal", "key", "", true, 10, "", true)))
                .isInstanceOf(BootFatherException.class);

        // Direct provider call also blocks SSRF
        BridgeConnectorConfig evilCfg = new BridgeConnectorConfig(
                99L, "evil", "Evil", "DIFY_WORKFLOW", "http://169.254.169.254", "k", "", 5);
        assertThatThrownBy(() -> strictDify.invoke(evilCfg, "probe", Map.of()))
                .isInstanceOf(BootFatherException.class);

        // mock:// connector creates cleanly and returns piiMaskingEnabled = true
        AiBridgeService.BridgeConnectorView view = strictService.createConnector(
                new AiBridgeService.SaveConnectorCommand(
                        "mock-pii-view", "Mock PII View", "DIFY_WORKFLOW",
                        "mock://dify/check", "", "", true, 15, "ok", true));
        assertThat(view.piiMaskingEnabled()).isTrue();
    }

    @Test
    @DisplayName("Pass 8 hardening: scrubs decrypted connector API key echoed in upstream HTTP 401/403 error responses")
    void scrubsConnectorApiKeyFromUpstreamErrorResponsesAndAuditLogs() {
        String secretKey = "app-bridge-secret-key-999888";
        wireMock.stubFor(WireMock.post(urlEqualTo("/workflows/run"))
                .willReturn(aResponse()
                        .withStatus(401)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"Invalid API key: " + secretKey + "\"}")));

        BridgeConnectorMapper connectorMapper = mock(BridgeConnectorMapper.class);
        AiEventLogMapper eventLogMapper = mock(AiEventLogMapper.class);
        SecurityBaselineProperties securityProps = new SecurityBaselineProperties();
        AiBridgePluginProperties pluginProps = new AiBridgePluginProperties();

        BridgeConnectorEntity entity = new BridgeConnectorEntity();
        entity.setId(202L);
        entity.setTenantId(0L);
        entity.setConnectorCode("dify-auth-fail");
        entity.setConnectorName("Dify Auth Fail");
        entity.setPlatformType("DIFY_WORKFLOW");
        entity.setEndpointUrl(wireMock.baseUrl());
        entity.setApiKeyEncrypted(SmCryptoToolkit.sm4EncryptCbc(secretKey, securityProps.getFieldSm4Key()));
        entity.setEnabled(1);
        entity.setTimeoutSeconds(10);
        when(connectorMapper.selectById(202L)).thenReturn(entity);

        AiBridgeService service = new AiBridgeService(
                connectorMapper, List.of(difyProvider), new PiiRedactionGuard(),
                eventLogMapper, securityProps, pluginProps, OutboundUrlGuard.allowLoopbackForTests());

        assertThatThrownBy(() -> service.invokeConnector(
                202L, new AiBridgeService.BridgeInvokeCommand("测试鉴权错误脱敏", Map.of())))
                .isInstanceOf(BootFatherException.class)
                .hasMessageContaining("****")
                .hasMessageNotContaining(secretKey);

        ArgumentCaptor<AiEventLogEntity> eventCaptor = ArgumentCaptor.forClass(AiEventLogEntity.class);
        verify(eventLogMapper).insert(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getErrorMessage())
                .contains("****")
                .doesNotContain(secretKey);
    }
}
