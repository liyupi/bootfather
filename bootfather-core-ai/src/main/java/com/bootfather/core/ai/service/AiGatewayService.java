package com.bootfather.core.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bootfather.core.ai.domain.AiConversationEntity;
import com.bootfather.core.ai.domain.AiEventLogEntity;
import com.bootfather.core.ai.domain.AiMessageEntity;
import com.bootfather.core.ai.domain.AiUsageLedgerEntity;
import com.bootfather.core.ai.guard.AiGuardContext;
import com.bootfather.core.ai.guard.AiGuardInterceptor;
import com.bootfather.core.ai.guard.OutputCompliancePostGuard;
import com.bootfather.core.ai.guard.PiiRedactionGuard;
import com.bootfather.core.ai.mapper.AiConversationMapper;
import com.bootfather.core.ai.mapper.AiEventLogMapper;
import com.bootfather.core.ai.mapper.AiMessageMapper;
import com.bootfather.core.ai.mapper.AiUsageLedgerMapper;
import com.bootfather.core.ai.rag.model.RagCitation;
import com.bootfather.core.ai.rag.model.RagSearchHit;
import com.bootfather.core.ai.rag.seam.EmbeddingProvider;
import com.bootfather.core.ai.rag.seam.VectorStoreSeam;
import com.bootfather.core.ai.seam.LlmChatProvider;
import com.bootfather.core.ai.seam.LlmCompletionRequest;
import com.bootfather.core.ai.seam.LlmCompletionResponse;
import com.bootfather.core.ai.seam.LlmMessage;
import com.bootfather.core.ai.seam.LlmProviderConfig;
import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.SensitiveWordFilterSeam;
import com.bootfather.core.framework.trace.TraceContext;
import com.bootfather.core.tenant.context.TenantContext;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

/**
 * BootFather AI 治理网关核心编排服务。
 *
 * <p>完整串联：Pre-Guard 瀑布流（注入拦截 → PII 脱敏 → Token 配额校验）→ 多模型候选链与故障自动降级
 * → 同步补全 / JDK 21 虚拟线程 SSE 流式输出 → 对话持久化 + {@code bf_ai_event_log} 不可篡改事件审计
 * （{@code Model-Visible ⟺ Logged}）+ {@code bf_ai_usage_ledger} 用量记账 → Post-Guard 钩子。</p>
 */
@Service
public class AiGatewayService {

    private static final Logger log = LoggerFactory.getLogger(AiGatewayService.class);
    private static final int MAX_HISTORY_MESSAGES = 20;
    private static final long SSE_TIMEOUT_MS = 180_000L;
    private static final int STREAM_COMPLIANCE_LOOKAHEAD = 32;

    private final AiProviderService providerService;
    private final List<LlmChatProvider> chatProviders;
    private final List<AiGuardInterceptor> guardInterceptors;
    private final PiiRedactionGuard piiRedactionGuard;
    private final AiConversationMapper conversationMapper;
    private final AiMessageMapper messageMapper;
    private final AiEventLogMapper eventLogMapper;
    private final AiUsageLedgerMapper usageLedgerMapper;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<VectorStoreSeam> vectorStoreProvider;
    private final ObjectProvider<EmbeddingProvider> embeddingProvider;
    private final TransactionTemplate transactionTemplate;

    public AiGatewayService(AiProviderService providerService,
                            List<LlmChatProvider> chatProviders,
                            List<AiGuardInterceptor> guardInterceptors,
                            PiiRedactionGuard piiRedactionGuard,
                            AiConversationMapper conversationMapper,
                            AiMessageMapper messageMapper,
                            AiEventLogMapper eventLogMapper,
                            AiUsageLedgerMapper usageLedgerMapper,
                            ObjectMapper objectMapper) {
        this(providerService, chatProviders, guardInterceptors, piiRedactionGuard,
                conversationMapper, messageMapper, eventLogMapper, usageLedgerMapper,
                objectMapper, null, null, null);
    }

    public AiGatewayService(AiProviderService providerService,
                            List<LlmChatProvider> chatProviders,
                            List<AiGuardInterceptor> guardInterceptors,
                            PiiRedactionGuard piiRedactionGuard,
                            AiConversationMapper conversationMapper,
                            AiMessageMapper messageMapper,
                            AiEventLogMapper eventLogMapper,
                            AiUsageLedgerMapper usageLedgerMapper,
                            ObjectMapper objectMapper,
                            ObjectProvider<VectorStoreSeam> vectorStoreProvider,
                            ObjectProvider<EmbeddingProvider> embeddingProvider) {
        this(providerService, chatProviders, guardInterceptors, piiRedactionGuard,
                conversationMapper, messageMapper, eventLogMapper, usageLedgerMapper,
                objectMapper, vectorStoreProvider, embeddingProvider, null);
    }

    @Autowired
    public AiGatewayService(AiProviderService providerService,
                            List<LlmChatProvider> chatProviders,
                            List<AiGuardInterceptor> guardInterceptors,
                            PiiRedactionGuard piiRedactionGuard,
                            AiConversationMapper conversationMapper,
                            AiMessageMapper messageMapper,
                            AiEventLogMapper eventLogMapper,
                            AiUsageLedgerMapper usageLedgerMapper,
                            ObjectMapper objectMapper,
                            ObjectProvider<VectorStoreSeam> vectorStoreProvider,
                            ObjectProvider<EmbeddingProvider> embeddingProvider,
                            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this.providerService = providerService;
        this.chatProviders = chatProviders;
        this.guardInterceptors = guardInterceptors.stream()
                .sorted(Comparator.comparingInt(AiGuardInterceptor::order))
                .toList();
        this.piiRedactionGuard = piiRedactionGuard;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.eventLogMapper = eventLogMapper;
        this.usageLedgerMapper = usageLedgerMapper;
        this.objectMapper = objectMapper;
        this.vectorStoreProvider = vectorStoreProvider;
        this.embeddingProvider = embeddingProvider;
        PlatformTransactionManager txManager = transactionManagerProvider == null
                ? null : transactionManagerProvider.getIfAvailable();
        this.transactionTemplate = txManager == null ? null : new TransactionTemplate(txManager);
    }

    public List<AiConversationView> listConversations(AuthSubject subject) {
        return conversationMapper.selectList(new LambdaQueryWrapper<AiConversationEntity>()
                        .eq(AiConversationEntity::getUserId, subject.userId())
                        .orderByDesc(AiConversationEntity::getUpdatedAt, AiConversationEntity::getId))
                .stream()
                .map(this::toConversationView)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public AiConversationView createConversation(AuthSubject subject, CreateConversationCommand command) {
        AiConversationEntity entity = new AiConversationEntity();
        entity.setUserId(subject.userId());
        entity.setDepartmentId(subject.departmentId() == null ? 0L : subject.departmentId());
        String title = (command != null && command.title() != null && !command.title().isBlank())
                ? command.title().trim() : "新建对话";
        entity.setTitle(truncate(title, 120));
        entity.setProviderCode(command != null && command.providerCode() != null ? command.providerCode().trim() : "");
        entity.setModelName(command != null && command.modelName() != null ? command.modelName().trim() : "");
        entity.setMessageCount(0);
        conversationMapper.insert(entity);
        return toConversationView(entity);
    }

    public List<AiMessageView> listMessages(AuthSubject subject, Long conversationId) {
        requireOwnedConversation(subject, conversationId);
        return messageMapper.selectList(new LambdaQueryWrapper<AiMessageEntity>()
                        .eq(AiMessageEntity::getConversationId, conversationId)
                        .orderByAsc(AiMessageEntity::getCreatedAt, AiMessageEntity::getId))
                .stream()
                .map(this::toMessageView)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteConversation(AuthSubject subject, Long conversationId) {
        AiConversationEntity entity = requireOwnedConversation(subject, conversationId);
        conversationMapper.deleteById(entity.getId());
    }

    /**
     * 执行单轮无状态同步补全（供权限感知 RAG、Agent 与工具编排复用完整护栏、降级路由与不可篡改审计闭环）。
     *
     * <p>为何与 {@link #completeChat} 分离：RAG / 工具编排属于单次问答任务，不向用户的多轮聊天会话列表写入噪声记录，
     * 但仍强制经过注入拦截、PII 脱敏、部门配额熔断、主备故障降级以及 {@code bf_ai_event_log} /
     * {@code bf_ai_usage_ledger} 落库闭环；若请求显式携带 {@code conversationId} 则自动委托至多轮会话路径。</p>
     *
     * @param subject 当前认证主体
     * @param request 补全请求
     * @return 标准化补全回复结果
     */
    public AiChatReply complete(AuthSubject subject, AiChatRequest request) {
        if (request != null && request.conversationId() != null) {
            return completeChat(subject, request);
        }
        validatePrompt(request);
        String traceId = currentOrNewTraceId();
        AiGuardContext guardContext = buildGuardContext(subject, request);

        runPreGuardsOrLogBlocked(guardContext, request, traceId);

        RagEnrichmentResult ragEnrichment = enrichSystemPromptWithRagIfRequested(
                subject, request, guardContext);
        List<LlmMessage> llmMessages = new ArrayList<>();
        if (ragEnrichment.systemPrompt() != null && !ragEnrichment.systemPrompt().isBlank()) {
            llmMessages.add(LlmMessage.system(ragEnrichment.systemPrompt().trim()));
        }
        llmMessages.add(LlmMessage.user(guardContext.getSanitizedPrompt()));

        List<LlmProviderConfig> candidates = providerService.resolveCandidateProviders(request.providerCode());
        ExecutionResult exec = executeSyncWithFallback(candidates, request, llmMessages, guardContext, traceId, null);

        LlmCompletionResponse normalizedResponse = normalizeReasoning(exec.response());
        LlmCompletionResponse guardedResponse = runPostGuardsOrLogBlocked(
                guardContext, normalizedResponse, null, exec.fallbackUsed(), traceId);
        Long eventLogId = persistStatelessOutcome(guardContext, guardedResponse, exec.fallbackUsed(), traceId);

        return new AiChatReply(
                null,
                null,
                eventLogId,
                guardedResponse.content(),
                guardedResponse.providerCode(),
                guardedResponse.modelName(),
                guardedResponse.promptTokens(),
                guardedResponse.completionTokens(),
                guardedResponse.totalTokens(),
                guardContext.getPiiRedactedCount(),
                exec.fallbackUsed(),
                guardedResponse.latencyMs(),
                guardContext.guardSummary(),
                traceId,
                ragEnrichment.citations(),
                guardedResponse.reasoningContent()
        );
    }

    /**
     * 执行同步对话补全（含护栏脱敏、可选权限感知 RAG 上下文注入与溯源引用、配额核验、故障自动降级、输出合规审查与审计落库）。
     *
     * @param subject 当前认证主体
     * @param request 对话请求
     * @return 标准化对话回复结果
     */
    public AiChatReply completeChat(AuthSubject subject, AiChatRequest request) {
        validatePrompt(request);
        String traceId = currentOrNewTraceId();
        AiGuardContext guardContext = buildGuardContext(subject, request);

        runPreGuardsOrLogBlocked(guardContext, request, traceId);

        AiConversationEntity conversation = resolveOrCreateConversation(subject, request, guardContext);
        RagEnrichmentResult ragEnrichment = enrichSystemPromptWithRagIfRequested(subject, request, guardContext);
        List<LlmMessage> llmMessages = buildLlmMessages(conversation.getId(), ragEnrichment.systemPrompt(),
                guardContext.getSanitizedPrompt());
        List<LlmProviderConfig> candidates = providerService.resolveCandidateProviders(request.providerCode());

        ExecutionResult exec = executeSyncWithFallback(candidates, request, llmMessages, guardContext, traceId,
                conversation.getId());

        LlmCompletionResponse normalizedResponse = normalizeReasoning(exec.response());
        LlmCompletionResponse guardedResponse = runPostGuardsOrLogBlocked(
                guardContext, normalizedResponse, conversation.getId(), exec.fallbackUsed(), traceId);
        PersistedOutcome persisted = persistSuccessOutcome(
                conversation, guardContext, guardedResponse, exec.fallbackUsed(), traceId);

        return new AiChatReply(
                conversation.getId(),
                persisted.assistantMessageId(),
                persisted.eventLogId(),
                guardedResponse.content(),
                guardedResponse.providerCode(),
                guardedResponse.modelName(),
                guardedResponse.promptTokens(),
                guardedResponse.completionTokens(),
                guardedResponse.totalTokens(),
                guardContext.getPiiRedactedCount(),
                exec.fallbackUsed(),
                guardedResponse.latencyMs(),
                guardContext.guardSummary(),
                traceId,
                ragEnrichment.citations(),
                guardedResponse.reasoningContent()
        );
    }

    /**
     * 执行 SSE 流式对话补全（前置护栏在请求线程同步裁决，支持可选 {@code kbIds} 权限感知 RAG 注入并在首帧发射
     * {@code citations} 溯源事件，支持 {@code reasoning} 推理链增量事件与 Post-Guard {@code blocked} 阻断审计）。
     *
     * @param subject 当前认证主体
     * @param request 对话请求
     * @return Spring MVC {@link SseEmitter} 流发射器
     */
    public SseEmitter streamChat(AuthSubject subject, AiChatRequest request) {
        validatePrompt(request);
        String traceId = currentOrNewTraceId();
        Long activeTenantId = resolveTenantId(subject);
        AiGuardContext guardContext = buildGuardContext(subject, request);

        // Pre-guards fail fast on HTTP request thread with standard 400/429 JSON error responses
        runPreGuardsOrLogBlocked(guardContext, request, traceId);

        AiConversationEntity conversation = resolveOrCreateConversation(subject, request, guardContext);
        RagEnrichmentResult ragEnrichment = enrichSystemPromptWithRagIfRequested(subject, request, guardContext);
        List<LlmMessage> llmMessages = buildLlmMessages(conversation.getId(), ragEnrichment.systemPrompt(),
                guardContext.getSanitizedPrompt());
        List<LlmProviderConfig> candidates = providerService.resolveCandidateProviders(request.providerCode());

        String initialEventName = null;
        Object initialPayload = null;
        if (!ragEnrichment.citations().isEmpty()) {
            Map<String, Object> citationEvent = new LinkedHashMap<>();
            citationEvent.put("citations", ragEnrichment.citations());
            citationEvent.put("retrievedCount", ragEnrichment.citations().size());
            citationEvent.put("vectorEngine", ragEnrichment.vectorEngine());
            initialEventName = "citations";
            initialPayload = citationEvent;
        }

        return launchStreamEmitter(activeTenantId, traceId, guardContext, request, candidates, llmMessages,
                conversation, initialEventName, initialPayload);
    }

    /**
     * 无状态 SSE 流式补全（供权限感知 RAG 流式问答在推送 token 前先行下发 {@code citations} 溯源事件，
     * 同时完整复用前置护栏、虚拟线程租户恢复、输出合规审查与不可篡改审计闭环）。
     *
     * @param subject           当前认证主体
     * @param request           补全请求
     * @param initialEventName  首帧前置 SSE 事件名（例如 {@code citations}，可为空）
     * @param initialPayload    首帧前置 SSE 事件载荷
     * @return Spring MVC {@link SseEmitter} 流发射器
     */
    public SseEmitter streamStatelessWithInitialEvent(AuthSubject subject,
                                                      AiChatRequest request,
                                                      String initialEventName,
                                                      Object initialPayload) {
        validatePrompt(request);
        String traceId = currentOrNewTraceId();
        Long activeTenantId = resolveTenantId(subject);
        AiGuardContext guardContext = buildGuardContext(subject, request);

        runPreGuardsOrLogBlocked(guardContext, request, traceId);

        List<LlmMessage> llmMessages = new ArrayList<>();
        // 使用已过前置护栏脱敏的 systemPrompt，严禁绕过脱敏直接透传原始 request.systemPrompt()
        if (guardContext.getSystemPrompt() != null && !guardContext.getSystemPrompt().isBlank()) {
            llmMessages.add(LlmMessage.system(guardContext.getSystemPrompt().trim()));
        }
        llmMessages.add(LlmMessage.user(guardContext.getSanitizedPrompt()));
        List<LlmProviderConfig> candidates = providerService.resolveCandidateProviders(request.providerCode());

        return launchStreamEmitter(activeTenantId, traceId, guardContext, request, candidates, llmMessages,
                null, initialEventName, initialPayload);
    }

    private SseEmitter launchStreamEmitter(Long activeTenantId,
                                           String traceId,
                                           AiGuardContext guardContext,
                                           AiChatRequest request,
                                           List<LlmProviderConfig> candidates,
                                           List<LlmMessage> llmMessages,
                                           AiConversationEntity conversation,
                                           String initialEventName,
                                           Object initialPayload) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        Long conversationId = conversation == null ? null : conversation.getId();
        Thread streamThread = Thread.ofVirtual().name("bf-ai-sse-" + traceId).unstarted(() -> {
            TraceContext.bind(traceId);
            long streamStartNanos = System.nanoTime();
            StreamProgressTracker progress = new StreamProgressTracker();
            try {
                if (initialEventName != null && !initialEventName.isBlank() && initialPayload != null) {
                    sendSseEvent(emitter, initialEventName, initialPayload);
                }
                StreamExecutionResult exec = executeStreamWithFallback(
                        activeTenantId, candidates, request, llmMessages, guardContext, emitter, progress);
                LlmCompletionResponse normalizedResponse = normalizeReasoning(exec.response());

                PostGuardOutcome postGuardOutcome = TenantContext.executeAsTenant(activeTenantId, () ->
                        evaluatePostGuardsForStream(guardContext, normalizedResponse, conversationId,
                                exec.fallbackUsed(), traceId));

                if (postGuardOutcome.blocked()) {
                    // Post-Guard 阻断流式输出：落库 BLOCKED 审计事件、严禁写入正常 assistant 消息、显式发射 blocked 事件
                    emitBlockedEventAndComplete(emitter, guardContext, postGuardOutcome.blockedReason(),
                            postGuardOutcome.blockedCode(), postGuardOutcome.blockedEventLogId(), traceId);
                    return;
                }

                // 全部合规检查通过后再将尾部未修改原文缓冲经 DFA 替换净化后刷新给前端，保证零违禁明文提前泄露且前后一致
                flushStreamTailBuffers(emitter, activeTenantId, exec);

                LlmCompletionResponse guardedResponse = postGuardOutcome.response();

                PersistedOutcome persisted = TenantContext.executeAsTenant(activeTenantId, () -> {
                    if (conversation != null) {
                        return persistSuccessOutcome(
                                conversation, guardContext, guardedResponse, exec.fallbackUsed(), traceId);
                    }
                    Long logId = persistStatelessOutcome(guardContext, guardedResponse, exec.fallbackUsed(), traceId);
                    return new PersistedOutcome(null, logId);
                });

                Map<String, Object> metaPayload = new LinkedHashMap<>();
                metaPayload.put("conversationId", conversationId);
                metaPayload.put("messageId", persisted.assistantMessageId());
                metaPayload.put("eventLogId", persisted.eventLogId());
                metaPayload.put("providerCode", guardedResponse.providerCode());
                metaPayload.put("modelName", guardedResponse.modelName());
                metaPayload.put("promptTokens", guardedResponse.promptTokens());
                metaPayload.put("completionTokens", guardedResponse.completionTokens());
                metaPayload.put("totalTokens", guardedResponse.totalTokens());
                metaPayload.put("piiRedactedCount", guardContext.getPiiRedactedCount());
                metaPayload.put("fallbackUsed", exec.fallbackUsed());
                metaPayload.put("latencyMs", guardedResponse.latencyMs());
                metaPayload.put("guardSummary", guardContext.guardSummary());
                metaPayload.put("traceId", traceId);
                if (guardedResponse.reasoningContent() != null && !guardedResponse.reasoningContent().isBlank()) {
                    metaPayload.put("reasoningContent", guardedResponse.reasoningContent());
                }
                sendSseEvent(emitter, "meta", metaPayload);

                Map<String, Object> donePayload = new LinkedHashMap<>(metaPayload);
                donePayload.put("content", guardedResponse.content());
                donePayload.put("finishReason", guardedResponse.finishReason());
                sendSseEvent(emitter, "done", donePayload);

                emitter.complete();
            } catch (StreamComplianceBlockedException blockedEx) {
                long latencyMs = Math.max(1L, (System.nanoTime() - streamStartNanos) / 1_000_000L);
                String reason = "模型输出触发企业敏感词合规拦截策略，已自动阻断";
                guardContext.addDecision("OUTPUT_COMPLIANCE:BLOCKED(" + blockedEx.matchedCount + ")");
                guardContext.setSanitizedOutput("[合规拦截] 模型输出触发平台敏感词阻断策略，已自动屏蔽。");
                LlmCompletionResponse partialResp = buildPartialResponse(
                        blockedEx.providerCode, blockedEx.modelName, llmMessages,
                        blockedEx.partialContent, blockedEx.partialReasoning, latencyMs, "content_filter");
                Long blockedEventId = null;
                try {
                    blockedEventId = TenantContext.executeAsTenant(activeTenantId, () -> persistPostGuardBlockedEvent(
                            guardContext, partialResp, conversationId, blockedEx.fallbackUsed, traceId, reason));
                } catch (Exception auditEx) {
                    log.warn("Failed to persist real-time blocked AI stream event [traceId={}]: {}",
                            traceId, auditEx.getMessage());
                }
                emitBlockedEventAndComplete(emitter, guardContext, reason,
                        StandardErrorCode.AI_GUARD_BLOCKED.code(), blockedEventId, traceId);
            } catch (Exception ex) {
                // 清除虚拟线程中断标志（onTimeout / onError 触发中断时 Reactor BlockingIterable 会保留中断位），
                // 确保 HikariCP 获取连接持久化失败审计事件与已消耗 Token 账单时不因 InterruptedException 丢账。
                boolean wasInterrupted = Thread.interrupted();
                String errorCode = (ex instanceof BootFatherException bfe)
                        ? bfe.getErrorCode().code() : StandardErrorCode.AI_PROVIDER_UNAVAILABLE.code();
                String rawErr = ex.getMessage() == null ? "上游模型流式调用失败" : ex.getMessage();
                String errMsg = scrubCandidateSecrets(rawErr, candidates);
                log.warn("AI stream execution failed [traceId={}, interrupted={}]: {}", traceId, wasInterrupted, errMsg);
                long latencyMs = Math.max(1L, (System.nanoTime() - streamStartNanos) / 1_000_000L);
                try {
                    TenantContext.runAsTenant(activeTenantId, () -> {
                        if (progress.hasEmittedOrReceivedOutput()) {
                            LlmCompletionResponse partialResp = buildPartialResponse(
                                    progress.providerCode != null ? progress.providerCode : request.providerCode(),
                                    progress.modelName != null ? progress.modelName : request.modelName(),
                                    llmMessages,
                                    progress.rawContent.toString(),
                                    progress.rawReasoning.toString(),
                                    latencyMs,
                                    "aborted");
                            appendFailedEventLog(guardContext, conversationId, partialResp.providerCode(),
                                    partialResp.modelName(), traceId, errMsg,
                                    buildAuditedModelOutput(partialResp.content(), partialResp.reasoningContent()),
                                    partialResp.promptTokens(), partialResp.completionTokens(),
                                    partialResp.totalTokens(), latencyMs);
                            recordUsageLedgerIfConsumed(guardContext, partialResp, LocalDateTime.now());
                        } else {
                            appendFailedEventLog(guardContext, conversationId, request.providerCode(),
                                    request.modelName(), traceId, errMsg);
                        }
                    });
                } catch (Exception auditEx) {
                    log.warn("Failed to persist failed AI stream audit event [traceId={}]: {}",
                            traceId, auditEx.getMessage());
                }
                if (wasInterrupted) {
                    Thread.currentThread().interrupt();
                }
                try {
                    sendSseEvent(emitter, "error", Map.of("code", errorCode, "message", errMsg, "traceId", traceId));
                    emitter.complete();
                } catch (Exception ignored) {
                    emitter.completeWithError(ex);
                }
            } finally {
                TenantContext.clear();
                TraceContext.clear();
            }
        });
        emitter.onTimeout(streamThread::interrupt);
        emitter.onError(err -> streamThread.interrupt());
        streamThread.start();
        return emitter;
    }

    private void emitBlockedEventAndComplete(SseEmitter emitter,
                                             AiGuardContext guardContext,
                                             String reason,
                                             String code,
                                             Long eventLogId,
                                             String traceId) {
        try {
            Map<String, Object> blockedPayload = new LinkedHashMap<>();
            blockedPayload.put("blocked", true);
            blockedPayload.put("reason", reason);
            blockedPayload.put("code", code);
            blockedPayload.put("eventLogId", eventLogId);
            blockedPayload.put("guardSummary", guardContext.guardSummary());
            blockedPayload.put("traceId", traceId);
            sendSseEvent(emitter, "blocked", blockedPayload);
            emitter.complete();
        } catch (Exception ignored) {
            emitter.complete();
        }
    }

    private void flushStreamTailBuffers(SseEmitter emitter, Long activeTenantId, StreamExecutionResult exec)
            throws IOException {
        SensitiveWordFilterSeam sensitiveFilter = resolveActiveSensitiveWordFilter();
        if (exec.pendingReasoning() != null && !exec.pendingReasoning().isEmpty()) {
            String sanitizedReasoning = sanitizeStreamTail(activeTenantId, sensitiveFilter, exec.pendingReasoning());
            if (!sanitizedReasoning.isEmpty()) {
                Map<String, Object> reasoningPayload = new LinkedHashMap<>();
                reasoningPayload.put("delta", sanitizedReasoning);
                reasoningPayload.put("reasoning", sanitizedReasoning);
                reasoningPayload.put("providerCode", exec.providerCode());
                reasoningPayload.put("modelName", exec.modelName());
                sendSseEvent(emitter, "reasoning", reasoningPayload);
            }
        }
        if (exec.pendingContent() != null && !exec.pendingContent().isEmpty()) {
            String sanitizedContent = sanitizeStreamTail(activeTenantId, sensitiveFilter, exec.pendingContent());
            if (!sanitizedContent.isEmpty()) {
                Map<String, Object> deltaPayload = new LinkedHashMap<>();
                deltaPayload.put("delta", sanitizedContent);
                deltaPayload.put("providerCode", exec.providerCode());
                deltaPayload.put("modelName", exec.modelName());
                sendSseEvent(emitter, "delta", deltaPayload);
            }
        }
    }

    private String sanitizeStreamTail(Long activeTenantId, SensitiveWordFilterSeam sensitiveFilter, String rawTail) {
        if (sensitiveFilter == null || rawTail == null || rawTail.isEmpty()) {
            return rawTail == null ? "" : rawTail;
        }
        SensitiveWordFilterSeam.SensitiveCheckResult check = TenantContext.executeAsTenant(
                activeTenantId, () -> sensitiveFilter.inspect(rawTail));
        return check == null || check.sanitized() == null ? rawTail : check.sanitized();
    }

    private ExecutionResult executeSyncWithFallback(List<LlmProviderConfig> candidates,
                                                    AiChatRequest request,
                                                    List<LlmMessage> llmMessages,
                                                    AiGuardContext guardContext,
                                                    String traceId,
                                                    Long conversationId) {
        String lastError = "无可用模型适配器";
        for (int i = 0; i < candidates.size(); i++) {
            LlmProviderConfig candidate = candidates.get(i);
            boolean fallback = i > 0;
            // Only apply explicit user modelName override on the primary provider; fallbacks use their own defaultModel
            LlmProviderConfig effectiveConfig = fallback ? candidate : candidate.withModelName(request.modelName());
            LlmChatProvider adapter = findAdapter(effectiveConfig.providerType());
            if (adapter == null) {
                lastError = "未注册模型适配器类型: " + effectiveConfig.providerType();
                guardContext.addDecision("FALLBACK_SKIP:" + effectiveConfig.providerCode());
                continue;
            }
            try {
                LlmCompletionRequest llmRequest = new LlmCompletionRequest(
                        effectiveConfig, llmMessages, request.temperature(), request.maxTokens());
                LlmCompletionResponse response = adapter.complete(llmRequest);
                if (fallback) {
                    guardContext.addDecision("FALLBACK_TO:" + effectiveConfig.providerCode());
                }
                return new ExecutionResult(response, fallback);
            } catch (Exception ex) {
                String rawErr = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                lastError = scrubProviderSecret(rawErr, effectiveConfig.apiKeyPlain());
                log.warn("AI provider [{}] failed, attempting fallback if available: {}",
                        effectiveConfig.providerCode(), lastError);
                guardContext.addDecision("PROVIDER_ERROR:" + effectiveConfig.providerCode());
            }
        }
        appendFailedEventLog(guardContext, conversationId, request.providerCode(), request.modelName(),
                traceId, lastError);
        throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                "所有候选模型提供方调用均失败: " + lastError);
    }

    private StreamExecutionResult executeStreamWithFallback(Long activeTenantId,
                                                            List<LlmProviderConfig> candidates,
                                                            AiChatRequest request,
                                                            List<LlmMessage> llmMessages,
                                                            AiGuardContext guardContext,
                                                            SseEmitter emitter,
                                                            StreamProgressTracker progress) {
        SensitiveWordFilterSeam sensitiveFilter = resolveActiveSensitiveWordFilter();
        String lastError = "无可用模型适配器";
        for (int i = 0; i < candidates.size(); i++) {
            LlmProviderConfig candidate = candidates.get(i);
            boolean fallback = i > 0;
            LlmProviderConfig effectiveConfig = fallback ? candidate : candidate.withModelName(request.modelName());
            LlmChatProvider adapter = findAdapter(effectiveConfig.providerType());
            if (adapter == null) {
                lastError = "未注册模型适配器类型: " + effectiveConfig.providerType();
                guardContext.addDecision("FALLBACK_SKIP:" + effectiveConfig.providerCode());
                continue;
            }
            AtomicBoolean emittedAnyChunk = new AtomicBoolean(false);
            StringBuilder pendingReasoning = new StringBuilder();
            StringBuilder pendingContent = new StringBuilder();
            StringBuilder rawReasoningWindow = new StringBuilder();
            StringBuilder rawContentWindow = new StringBuilder();
            int lookahead = resolveStreamComplianceLookahead(activeTenantId, sensitiveFilter);
            progress.resetForCandidate(effectiveConfig.providerCode(), effectiveConfig.modelName());
            try {
                LlmCompletionRequest llmRequest = new LlmCompletionRequest(
                        effectiveConfig, llmMessages, request.temperature(), request.maxTokens());
                LlmCompletionResponse response = adapter.stream(llmRequest, chunk -> {
                    if (chunk == null || chunk.done()) {
                        return;
                    }
                    if (chunk.reasoningDelta() != null && !chunk.reasoningDelta().isEmpty()) {
                        progress.rawReasoning.append(chunk.reasoningDelta());
                        String safeFlush = filterStreamDelta(
                                activeTenantId, sensitiveFilter, lookahead, rawReasoningWindow,
                                pendingReasoning, chunk.reasoningDelta(), effectiveConfig, fallback, progress);
                        if (!safeFlush.isEmpty()) {
                            emittedAnyChunk.set(true);
                            Map<String, Object> reasoningPayload = new LinkedHashMap<>();
                            reasoningPayload.put("delta", safeFlush);
                            reasoningPayload.put("reasoning", safeFlush);
                            reasoningPayload.put("providerCode", effectiveConfig.providerCode());
                            reasoningPayload.put("modelName", effectiveConfig.modelName());
                            sendSseEventUnchecked(emitter, "reasoning", reasoningPayload);
                        }
                    }
                    if (chunk.delta() != null && !chunk.delta().isEmpty()) {
                        progress.rawContent.append(chunk.delta());
                        String safeFlush = filterStreamDelta(
                                activeTenantId, sensitiveFilter, lookahead, rawContentWindow,
                                pendingContent, chunk.delta(), effectiveConfig, fallback, progress);
                        if (!safeFlush.isEmpty()) {
                            emittedAnyChunk.set(true);
                            Map<String, Object> deltaPayload = new LinkedHashMap<>();
                            deltaPayload.put("delta", safeFlush);
                            deltaPayload.put("providerCode", effectiveConfig.providerCode());
                            deltaPayload.put("modelName", effectiveConfig.modelName());
                            sendSseEventUnchecked(emitter, "delta", deltaPayload);
                        }
                    }
                });
                if (fallback) {
                    guardContext.addDecision("FALLBACK_TO:" + effectiveConfig.providerCode());
                }
                return new StreamExecutionResult(
                        response,
                        fallback,
                        effectiveConfig.providerCode(),
                        effectiveConfig.modelName(),
                        pendingReasoning.toString(),
                        pendingContent.toString());
            } catch (StreamComplianceBlockedException blockedEx) {
                throw blockedEx;
            } catch (Exception ex) {
                String rawErr = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                lastError = scrubProviderSecret(rawErr, effectiveConfig.apiKeyPlain());
                log.warn("AI streaming provider [{}] failed (emittedAny={}): {}",
                        effectiveConfig.providerCode(), emittedAnyChunk.get(), lastError);
                guardContext.addDecision("PROVIDER_ERROR:" + effectiveConfig.providerCode());
                if (emittedAnyChunk.get() || Thread.currentThread().isInterrupted()) {
                    // Already sent partial tokens to client or caller timed out/disconnected;
                    // abort immediately without invoking fallback providers or wiping partial billing progress
                    throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                            "流式输出中断: " + lastError, ex);
                }
            }
        }
        throw new BootFatherException(StandardErrorCode.AI_PROVIDER_UNAVAILABLE,
                "所有候选流式模型提供方调用均失败: " + lastError);
    }

    /**
     * 对流式增量实施滑窗 DFA 实时合规审查：先基于未修改的原始滑窗判定 BLOCK（防止较短 REPLACE 词就地替换后
     * 遮蔽跨分片重叠的较长 BLOCK 词），再保持 {@code pendingBuffer} 为未修改原文并仅在安全切分点（不切穿跨分片
     * 敏感词）执行 REPLACE 放行，确保流式前缀脱敏与流尾全量 {@link OutputCompliancePostGuard} 最长匹配 100% 一致。
     */
    private String filterStreamDelta(Long activeTenantId,
                                     SensitiveWordFilterSeam sensitiveFilter,
                                     int lookahead,
                                     StringBuilder rawWindow,
                                     StringBuilder pendingBuffer,
                                     String incomingDelta,
                                     LlmProviderConfig cfg,
                                     boolean fallback,
                                     StreamProgressTracker progress) {
        if (sensitiveFilter == null) {
            return incomingDelta;
        }
        rawWindow.append(incomingDelta);
        String rawSnapshot = rawWindow.toString();
        SensitiveWordFilterSeam.SensitiveCheckResult rawCheck = TenantContext.executeAsTenant(
                activeTenantId, () -> sensitiveFilter.inspect(rawSnapshot));
        if (rawCheck != null && rawCheck.hasMatches() && rawCheck.blockAction()) {
            throw new StreamComplianceBlockedException(
                    cfg.providerCode(),
                    cfg.modelName(),
                    fallback,
                    progress.rawContent.toString(),
                    progress.rawReasoning.toString(),
                    rawCheck.matchedWords().size());
        }
        int maxRawKeep = Math.max(lookahead, STREAM_COMPLIANCE_LOOKAHEAD) * 2;
        if (rawWindow.length() > maxRawKeep) {
            rawWindow.delete(0, rawWindow.length() - maxRawKeep);
        }

        pendingBuffer.append(incomingDelta);
        if (pendingBuffer.length() <= lookahead) {
            return "";
        }
        String fullRaw = pendingBuffer.toString();
        SensitiveWordFilterSeam.SensitiveCheckResult fullCheck = TenantContext.executeAsTenant(
                activeTenantId, () -> sensitiveFilter.inspect(fullRaw));
        if (fullCheck != null && fullCheck.hasMatches() && fullCheck.blockAction()) {
            throw new StreamComplianceBlockedException(
                    cfg.providerCode(),
                    cfg.modelName(),
                    fallback,
                    progress.rawContent.toString(),
                    progress.rawReasoning.toString(),
                    fullCheck.matchedWords().size());
        }
        String fullSanitized = (fullCheck == null || fullCheck.sanitized() == null) ? fullRaw : fullCheck.sanitized();
        int safeEnd = fullRaw.length() - lookahead;
        int minCut = Math.max(1, safeEnd - lookahead);
        // 寻找不横跨任何敏感词边界的最大切分点，保持尾部 lookahead 原文不被提前就地改写
        for (int cut = safeEnd; cut >= minCut; cut--) {
            String headRaw = fullRaw.substring(0, cut);
            String tailRaw = fullRaw.substring(cut);
            SensitiveWordFilterSeam.SensitiveCheckResult headCheck = TenantContext.executeAsTenant(
                    activeTenantId, () -> sensitiveFilter.inspect(headRaw));
            SensitiveWordFilterSeam.SensitiveCheckResult tailCheck = TenantContext.executeAsTenant(
                    activeTenantId, () -> sensitiveFilter.inspect(tailRaw));
            String headSanitized = (headCheck == null || headCheck.sanitized() == null) ? headRaw : headCheck.sanitized();
            String tailSanitized = (tailCheck == null || tailCheck.sanitized() == null) ? tailRaw : tailCheck.sanitized();
            if (fullSanitized.equals(headSanitized + tailSanitized)) {
                pendingBuffer.delete(0, cut);
                return headSanitized;
            }
        }
        // 极少数场景下某个词从 0 开始并横跨 safeEnd，等待后续分片越过该词末尾（至多双倍前瞻后兜底放行）
        if (fullRaw.length() < lookahead * 2) {
            return "";
        }
        String fallbackHead = fullRaw.substring(0, safeEnd);
        SensitiveWordFilterSeam.SensitiveCheckResult fallbackCheck = TenantContext.executeAsTenant(
                activeTenantId, () -> sensitiveFilter.inspect(fallbackHead));
        pendingBuffer.delete(0, safeEnd);
        return (fallbackCheck == null || fallbackCheck.sanitized() == null) ? fallbackHead : fallbackCheck.sanitized();
    }

    static String scrubProviderSecret(String message, String apiKeyPlain) {
        if (message == null || message.isEmpty()) {
            return "";
        }
        if (apiKeyPlain == null || apiKeyPlain.isBlank()) {
            return message;
        }
        String trimmed = apiKeyPlain.trim();
        String scrubbed = message;
        if (trimmed.length() >= 4) {
            scrubbed = scrubbed.replace(trimmed, "****");
            if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
                String bare = trimmed.substring(7).trim();
                if (bare.length() >= 4) {
                    scrubbed = scrubbed.replace(bare, "****");
                }
            }
        }
        return scrubbed;
    }

    private static String scrubCandidateSecrets(String message, List<LlmProviderConfig> candidates) {
        String result = message == null ? "" : message;
        if (candidates == null || result.isEmpty()) {
            return result;
        }
        for (LlmProviderConfig candidate : candidates) {
            if (candidate != null) {
                result = scrubProviderSecret(result, candidate.apiKeyPlain());
            }
        }
        return result;
    }

    private int resolveStreamComplianceLookahead(Long activeTenantId, SensitiveWordFilterSeam sensitiveFilter) {
        if (sensitiveFilter == null) {
            return 0;
        }
        Integer maxLen = TenantContext.executeAsTenant(activeTenantId, sensitiveFilter::maxWordLength);
        int effectiveMax = maxLen == null ? 0 : maxLen;
        // 至少保留 32 字符前瞻，并在存在长敏感词时自适应扩展至词表最大长度（上限 128，对齐 bf_infra_sensitive_word.word）
        return Math.min(128, Math.max(STREAM_COMPLIANCE_LOOKAHEAD, effectiveMax));
    }

    private SensitiveWordFilterSeam resolveActiveSensitiveWordFilter() {
        for (AiGuardInterceptor guard : guardInterceptors) {
            if (guard instanceof OutputCompliancePostGuard outputGuard) {
                SensitiveWordFilterSeam filter = outputGuard.activeFilter();
                if (filter != null) {
                    return filter;
                }
            }
        }
        return null;
    }

    private void runPreGuardsOrLogBlocked(AiGuardContext guardContext, AiChatRequest request, String traceId) {
        try {
            for (AiGuardInterceptor guard : guardInterceptors) {
                guard.preExecute(guardContext);
            }
        } catch (BootFatherException ex) {
            // Defensively redact any PII even if blocked before PiiRedactionGuard ran (e.g., PromptInjectionGuard)
            String safeUserPrompt = piiRedactionGuard.redactText(guardContext.getSanitizedPrompt()).text();
            String safeSysPrompt = (guardContext.getSystemPrompt() == null || guardContext.getSystemPrompt().isBlank())
                    ? "" : piiRedactionGuard.redactText(guardContext.getSystemPrompt()).text();
            String safeInput = safeSysPrompt.isBlank()
                    ? safeUserPrompt
                    : "[SYSTEM] " + safeSysPrompt.trim() + "\n[USER] " + safeUserPrompt;
            AiEventLogEntity event = new AiEventLogEntity();
            event.setTenantId(guardContext.getTenantId());
            event.setTraceId(traceId);
            event.setConversationId(request.conversationId());
            event.setUserId(guardContext.getUserId());
            event.setUsername(guardContext.getUsername());
            event.setDepartmentId(guardContext.getDepartmentId());
            event.setProviderCode(request.providerCode() == null ? "" : request.providerCode().trim());
            event.setModelName(request.modelName() == null ? "" : request.modelName().trim());
            event.setSanitizedInput(safeInput);
            event.setModelOutput("");
            event.setGuardSummary(truncate(guardContext.guardSummary(), 500));
            event.setPiiRedactedCount(guardContext.getPiiRedactedCount());
            event.setPromptTokens(0);
            event.setCompletionTokens(0);
            event.setTotalTokens(0);
            event.setLatencyMs(0L);
            event.setStatus("BLOCKED");
            event.setErrorMessage(truncate(ex.getMessage(), 1000));
            event.setFallbackUsed(0);
            event.setCreatedAt(LocalDateTime.now());
            eventLogMapper.insert(event);
            throw ex;
        }
    }

    private LlmCompletionResponse runPostGuardsOrLogBlocked(AiGuardContext guardContext,
                                                          LlmCompletionResponse response,
                                                          Long conversationId,
                                                          boolean fallbackUsed,
                                                          String traceId) {
        try {
            for (AiGuardInterceptor guard : guardInterceptors) {
                guard.postExecute(guardContext, response);
            }
            if (guardContext.getSanitizedOutput() != null || guardContext.getSanitizedReasoningOutput() != null) {
                return withReplacedContent(response,
                        guardContext.getSanitizedOutput() != null ? guardContext.getSanitizedOutput() : response.content(),
                        guardContext.getSanitizedReasoningOutput() != null
                                ? guardContext.getSanitizedReasoningOutput() : response.reasoningContent());
            }
            return response;
        } catch (BootFatherException ex) {
            LocalDateTime now = LocalDateTime.now();
            AiEventLogEntity event = new AiEventLogEntity();
            event.setTenantId(guardContext.getTenantId());
            event.setTraceId(traceId);
            event.setConversationId(conversationId);
            event.setUserId(guardContext.getUserId());
            event.setUsername(guardContext.getUsername());
            event.setDepartmentId(guardContext.getDepartmentId());
            event.setProviderCode(response.providerCode());
            event.setModelName(response.modelName());
            event.setSanitizedInput(buildAuditedInput(guardContext));
            event.setModelOutput(guardContext.getSanitizedOutput() == null ? "" : guardContext.getSanitizedOutput());
            event.setGuardSummary(truncate(guardContext.guardSummary(), 500));
            event.setPiiRedactedCount(guardContext.getPiiRedactedCount());
            event.setPromptTokens(response.promptTokens());
            event.setCompletionTokens(response.completionTokens());
            event.setTotalTokens(response.totalTokens());
            event.setLatencyMs(response.latencyMs());
            event.setStatus("BLOCKED");
            event.setErrorMessage(truncate(ex.getMessage(), 1000));
            event.setFallbackUsed(fallbackUsed ? 1 : 0);
            event.setCreatedAt(now);
            eventLogMapper.insert(event);
            // 上游模型已真实消耗 Token，即便输出被 Post-Guard 阻断也必须计入配额与成本账本，防止恶意诱导绕过配额上限
            recordUsageLedgerIfConsumed(guardContext, response, now);
            throw ex;
        }
    }

    private PostGuardOutcome evaluatePostGuardsForStream(AiGuardContext guardContext,
                                                         LlmCompletionResponse response,
                                                         Long conversationId,
                                                         boolean fallbackUsed,
                                                         String traceId) {
        try {
            for (AiGuardInterceptor guard : guardInterceptors) {
                guard.postExecute(guardContext, response);
            }
            LlmCompletionResponse finalResp = (guardContext.getSanitizedOutput() != null
                    || guardContext.getSanitizedReasoningOutput() != null)
                    ? withReplacedContent(response,
                            guardContext.getSanitizedOutput() != null
                                    ? guardContext.getSanitizedOutput() : response.content(),
                            guardContext.getSanitizedReasoningOutput() != null
                                    ? guardContext.getSanitizedReasoningOutput() : response.reasoningContent())
                    : response;
            return new PostGuardOutcome(finalResp, false, null, null, null);
        } catch (BootFatherException ex) {
            String reason = ex.getMessage() == null ? "模型输出触发合规拦截策略" : ex.getMessage();
            log.warn("Post-guard blocked streamed AI output [traceId={}]: {}", traceId, reason);
            Long blockedEventId = persistPostGuardBlockedEvent(
                    guardContext, response, conversationId, fallbackUsed, traceId, reason);
            return new PostGuardOutcome(response, true, reason, ex.getErrorCode().code(), blockedEventId);
        }
    }

    private Long persistPostGuardBlockedEvent(AiGuardContext guardContext,
                                              LlmCompletionResponse response,
                                              Long conversationId,
                                              boolean fallbackUsed,
                                              String traceId,
                                              String errorMessage) {
        LocalDateTime now = LocalDateTime.now();
        AiEventLogEntity event = new AiEventLogEntity();
        event.setTenantId(guardContext.getTenantId());
        event.setTraceId(traceId);
        event.setConversationId(conversationId);
        event.setUserId(guardContext.getUserId());
        event.setUsername(guardContext.getUsername());
        event.setDepartmentId(guardContext.getDepartmentId());
        event.setProviderCode(response.providerCode());
        event.setModelName(response.modelName());
        event.setSanitizedInput(buildAuditedInput(guardContext));
        event.setModelOutput(guardContext.getSanitizedOutput() == null ? "" : guardContext.getSanitizedOutput());
        event.setGuardSummary(truncate(guardContext.guardSummary(), 500));
        event.setPiiRedactedCount(guardContext.getPiiRedactedCount());
        event.setPromptTokens(response.promptTokens());
        event.setCompletionTokens(response.completionTokens());
        event.setTotalTokens(response.totalTokens());
        event.setLatencyMs(response.latencyMs());
        event.setStatus("BLOCKED");
        event.setErrorMessage(truncate(errorMessage, 1000));
        event.setFallbackUsed(fallbackUsed ? 1 : 0);
        event.setCreatedAt(now);
        eventLogMapper.insert(event);
        recordUsageLedgerIfConsumed(guardContext, response, now);
        return event.getId();
    }

    private void recordUsageLedgerIfConsumed(AiGuardContext guardContext,
                                             LlmCompletionResponse response,
                                             LocalDateTime now) {
        if (response == null || response.totalTokens() <= 0) {
            return;
        }
        AiUsageLedgerEntity ledger = new AiUsageLedgerEntity();
        ledger.setTenantId(guardContext.getTenantId());
        ledger.setUserId(guardContext.getUserId());
        ledger.setDepartmentId(guardContext.getDepartmentId());
        ledger.setProviderCode(response.providerCode());
        ledger.setModelName(response.modelName());
        ledger.setPromptTokens(response.promptTokens());
        ledger.setCompletionTokens(response.completionTokens());
        ledger.setTotalTokens(response.totalTokens());
        ledger.setUsageDate(LocalDate.now());
        ledger.setCreatedAt(now);
        usageLedgerMapper.insert(ledger);
    }

    private String buildAuditedInput(AiGuardContext guardContext) {
        String userPrompt = guardContext.getSanitizedPrompt() == null ? "" : guardContext.getSanitizedPrompt();
        String sysPrompt = guardContext.getSystemPrompt();
        if (sysPrompt == null || sysPrompt.isBlank()) {
            return userPrompt;
        }
        return "[SYSTEM] " + sysPrompt.trim() + "\n[USER] " + userPrompt;
    }

    private LlmCompletionResponse normalizeReasoning(LlmCompletionResponse response) {
        if (response == null || response.content() == null || !response.content().contains("<think>")) {
            return response;
        }
        String raw = response.content();
        StringBuilder reasoning = new StringBuilder();
        if (response.reasoningContent() != null && !response.reasoningContent().isBlank()) {
            reasoning.append(response.reasoningContent());
        }
        StringBuilder clean = new StringBuilder();
        int cursor = 0;
        while (cursor < raw.length()) {
            int open = raw.indexOf("<think>", cursor);
            if (open < 0) {
                clean.append(raw, cursor, raw.length());
                break;
            }
            clean.append(raw, cursor, open);
            int close = raw.indexOf("</think>", open + 7);
            if (close < 0) {
                reasoning.append(raw, open + 7, raw.length());
                break;
            }
            reasoning.append(raw, open + 7, close);
            cursor = close + 8;
        }
        String resolvedReasoning = reasoning.isEmpty() ? null : reasoning.toString();
        return new LlmCompletionResponse(
                clean.toString().stripLeading(),
                response.promptTokens(),
                response.completionTokens(),
                response.totalTokens(),
                response.providerCode(),
                response.modelName(),
                response.finishReason(),
                response.latencyMs(),
                resolvedReasoning
        );
    }

    private LlmCompletionResponse withReplacedContent(LlmCompletionResponse original,
                                                      String newContent,
                                                      String newReasoningContent) {
        return new LlmCompletionResponse(
                newContent,
                original.promptTokens(),
                original.completionTokens(),
                original.totalTokens(),
                original.providerCode(),
                original.modelName(),
                original.finishReason(),
                original.latencyMs(),
                newReasoningContent
        );
    }

    private RagEnrichmentResult enrichSystemPromptWithRagIfRequested(AuthSubject subject,
                                                                     AiChatRequest request,
                                                                     AiGuardContext guardContext) {
        // 使用已过前置护栏校验/脱敏后的 systemPrompt，严禁取原始 request.systemPrompt()
        String baseSystem = guardContext.getSystemPrompt();
        if (request.kbIds() == null || request.kbIds().isEmpty()
                || vectorStoreProvider == null || embeddingProvider == null) {
            return new RagEnrichmentResult(baseSystem, List.of(), "");
        }
        VectorStoreSeam vectorStore = vectorStoreProvider.getIfAvailable();
        EmbeddingProvider embedder = embeddingProvider.getIfAvailable();
        if (vectorStore == null || embedder == null) {
            return new RagEnrichmentResult(baseSystem, List.of(), "");
        }
        float[] queryVec = embedder.embed(guardContext.getSanitizedPrompt());
        List<RagSearchHit> hits = vectorStore.searchAuthorized(
                subject, queryVec, guardContext.getSanitizedPrompt(), request.kbIds(), 5);
        if (hits == null || hits.isEmpty()) {
            guardContext.addDecision("RAG_CONTEXT:EMPTY");
            return new RagEnrichmentResult(baseSystem, List.of(), vectorStore.engineName());
        }
        guardContext.addDecision("RAG_CONTEXT:INJECTED(" + hits.size() + ")");
        com.bootfather.core.ai.guard.PiiRedactionGuard piiGuard = findPiiRedactionGuard();
        List<RagCitation> citations = new ArrayList<>(hits.size());
        StringBuilder sb = new StringBuilder();
        if (baseSystem != null && !baseSystem.isBlank()) {
            sb.append(baseSystem.trim()).append("\n\n");
        }
        sb.append("以下是当前用户通过 RBAC 权限校验的关联知识库参考资料，请优先结合这些资料作答并标明引用编号：\n");
        for (int i = 0; i < hits.size(); i++) {
            RagSearchHit hit = hits.get(i);
            String chunkText = hit.content();
            if (piiGuard != null && chunkText != null && !chunkText.isEmpty()) {
                var redacted = piiGuard.redactText(chunkText);
                chunkText = redacted.text();
                guardContext.incrementPiiRedactedCount(redacted.redactedCount());
            }
            citations.add(new RagCitation(
                    i + 1,
                    hit.chunkId(),
                    hit.kbId(),
                    hit.documentId(),
                    hit.documentTitle(),
                    hit.chunkIndex(),
                    chunkText,
                    hit.score(),
                    hit.departmentId(),
                    hit.visibilityScope()
            ));
            sb.append('[').append(i + 1).append("] 《").append(hit.documentTitle())
                    .append("》: ").append(chunkText).append('\n');
        }
        String enrichedSystem = sb.toString();
        guardContext.setSystemPrompt(enrichedSystem);
        return new RagEnrichmentResult(enrichedSystem, List.copyOf(citations), vectorStore.engineName());
    }

    private com.bootfather.core.ai.guard.PiiRedactionGuard findPiiRedactionGuard() {
        for (AiGuardInterceptor guard : guardInterceptors) {
            if (guard instanceof com.bootfather.core.ai.guard.PiiRedactionGuard pii) {
                return pii;
            }
        }
        return null;
    }

    private PersistedOutcome persistSuccessOutcome(AiConversationEntity conversation,
                                                   AiGuardContext guardContext,
                                                   LlmCompletionResponse response,
                                                   boolean fallbackUsed,
                                                   String traceId) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> doPersistSuccessOutcome(
                    conversation, guardContext, response, fallbackUsed, traceId));
        }
        return doPersistSuccessOutcome(conversation, guardContext, response, fallbackUsed, traceId);
    }

    private PersistedOutcome doPersistSuccessOutcome(AiConversationEntity conversation,
                                                     AiGuardContext guardContext,
                                                     LlmCompletionResponse response,
                                                     boolean fallbackUsed,
                                                     String traceId) {
        LocalDateTime now = LocalDateTime.now();

        AiMessageEntity userMsg = new AiMessageEntity();
        userMsg.setTenantId(guardContext.getTenantId());
        userMsg.setConversationId(conversation.getId());
        userMsg.setRole("user");
        userMsg.setContent(guardContext.getSanitizedPrompt());
        userMsg.setProviderCode(response.providerCode());
        userMsg.setModelName(response.modelName());
        userMsg.setPromptTokens(response.promptTokens());
        userMsg.setCompletionTokens(0);
        userMsg.setPiiRedactedCount(guardContext.getPiiRedactedCount());
        userMsg.setCreatedAt(now);
        messageMapper.insert(userMsg);

        AiMessageEntity assistantMsg = new AiMessageEntity();
        assistantMsg.setTenantId(guardContext.getTenantId());
        assistantMsg.setConversationId(conversation.getId());
        assistantMsg.setRole("assistant");
        assistantMsg.setContent(response.content());
        assistantMsg.setProviderCode(response.providerCode());
        assistantMsg.setModelName(response.modelName());
        assistantMsg.setPromptTokens(response.promptTokens());
        assistantMsg.setCompletionTokens(response.completionTokens());
        assistantMsg.setPiiRedactedCount(0);
        assistantMsg.setCreatedAt(now.plusNanos(1_000_000L));
        messageMapper.insert(assistantMsg);

        // 原子 SQL 递增消息计数，彻底杜绝同会话并发多轮请求因加载期旧 @Version 静默丢失 message_count 更新
        int updated = conversationMapper.incrementMessageCountAndModel(
                conversation.getId(), 2, response.providerCode(), response.modelName(), now);
        if (updated == 0) {
            log.warn("Conversation [id={}] atomic message_count increment affected 0 rows (possibly deleted)",
                    conversation.getId());
        }

        AiEventLogEntity event = new AiEventLogEntity();
        event.setTenantId(guardContext.getTenantId());
        event.setTraceId(traceId);
        event.setConversationId(conversation.getId());
        event.setUserId(guardContext.getUserId());
        event.setUsername(guardContext.getUsername());
        event.setDepartmentId(guardContext.getDepartmentId());
        event.setProviderCode(response.providerCode());
        event.setModelName(response.modelName());
        event.setSanitizedInput(buildAuditedInput(guardContext));
        event.setModelOutput(buildAuditedModelOutput(response.content(), response.reasoningContent()));
        event.setGuardSummary(truncate(guardContext.guardSummary(), 500));
        event.setPiiRedactedCount(guardContext.getPiiRedactedCount());
        event.setPromptTokens(response.promptTokens());
        event.setCompletionTokens(response.completionTokens());
        event.setTotalTokens(response.totalTokens());
        event.setLatencyMs(response.latencyMs());
        event.setStatus("SUCCESS");
        event.setErrorMessage("");
        event.setFallbackUsed(fallbackUsed ? 1 : 0);
        event.setCreatedAt(now);
        eventLogMapper.insert(event);

        AiUsageLedgerEntity ledger = new AiUsageLedgerEntity();
        ledger.setTenantId(guardContext.getTenantId());
        ledger.setUserId(guardContext.getUserId());
        ledger.setDepartmentId(guardContext.getDepartmentId());
        ledger.setProviderCode(response.providerCode());
        ledger.setModelName(response.modelName());
        ledger.setPromptTokens(response.promptTokens());
        ledger.setCompletionTokens(response.completionTokens());
        ledger.setTotalTokens(response.totalTokens());
        ledger.setUsageDate(LocalDate.now());
        ledger.setCreatedAt(now);
        usageLedgerMapper.insert(ledger);

        return new PersistedOutcome(assistantMsg.getId(), event.getId());
    }

    private Long persistStatelessOutcome(AiGuardContext guardContext,
                                         LlmCompletionResponse response,
                                         boolean fallbackUsed,
                                         String traceId) {
        LocalDateTime now = LocalDateTime.now();

        AiEventLogEntity event = new AiEventLogEntity();
        event.setTenantId(guardContext.getTenantId());
        event.setTraceId(traceId);
        event.setConversationId(null);
        event.setUserId(guardContext.getUserId());
        event.setUsername(guardContext.getUsername());
        event.setDepartmentId(guardContext.getDepartmentId());
        event.setProviderCode(response.providerCode());
        event.setModelName(response.modelName());
        event.setSanitizedInput(buildAuditedInput(guardContext));
        event.setModelOutput(buildAuditedModelOutput(response.content(), response.reasoningContent()));
        event.setGuardSummary(truncate(guardContext.guardSummary(), 500));
        event.setPiiRedactedCount(guardContext.getPiiRedactedCount());
        event.setPromptTokens(response.promptTokens());
        event.setCompletionTokens(response.completionTokens());
        event.setTotalTokens(response.totalTokens());
        event.setLatencyMs(response.latencyMs());
        event.setStatus("SUCCESS");
        event.setErrorMessage("");
        event.setFallbackUsed(fallbackUsed ? 1 : 0);
        event.setCreatedAt(now);
        eventLogMapper.insert(event);

        AiUsageLedgerEntity ledger = new AiUsageLedgerEntity();
        ledger.setTenantId(guardContext.getTenantId());
        ledger.setUserId(guardContext.getUserId());
        ledger.setDepartmentId(guardContext.getDepartmentId());
        ledger.setProviderCode(response.providerCode());
        ledger.setModelName(response.modelName());
        ledger.setPromptTokens(response.promptTokens());
        ledger.setCompletionTokens(response.completionTokens());
        ledger.setTotalTokens(response.totalTokens());
        ledger.setUsageDate(LocalDate.now());
        ledger.setCreatedAt(now);
        usageLedgerMapper.insert(ledger);

        return event.getId();
    }

    private void appendFailedEventLog(AiGuardContext guardContext,
                                      Long conversationId,
                                      String providerCode,
                                      String modelName,
                                      String traceId,
                                      String errorMessage) {
        appendFailedEventLog(guardContext, conversationId, providerCode, modelName,
                traceId, errorMessage, "", 0, 0, 0, 0L);
    }

    private void appendFailedEventLog(AiGuardContext guardContext,
                                      Long conversationId,
                                      String providerCode,
                                      String modelName,
                                      String traceId,
                                      String errorMessage,
                                      String partialModelOutput,
                                      int promptTokens,
                                      int completionTokens,
                                      int totalTokens,
                                      long latencyMs) {
        AiEventLogEntity event = new AiEventLogEntity();
        event.setTenantId(guardContext.getTenantId());
        event.setTraceId(traceId);
        event.setConversationId(conversationId);
        event.setUserId(guardContext.getUserId());
        event.setUsername(guardContext.getUsername());
        event.setDepartmentId(guardContext.getDepartmentId());
        event.setProviderCode(providerCode == null ? "" : providerCode.trim());
        event.setModelName(modelName == null ? "" : modelName.trim());
        event.setSanitizedInput(buildAuditedInput(guardContext));
        event.setModelOutput(partialModelOutput == null ? "" : partialModelOutput);
        event.setGuardSummary(truncate(guardContext.guardSummary(), 500));
        event.setPiiRedactedCount(guardContext.getPiiRedactedCount());
        event.setPromptTokens(Math.max(0, promptTokens));
        event.setCompletionTokens(Math.max(0, completionTokens));
        event.setTotalTokens(Math.max(0, totalTokens));
        event.setLatencyMs(Math.max(0L, latencyMs));
        event.setStatus("FAILED");
        event.setErrorMessage(truncate(errorMessage, 1000));
        event.setFallbackUsed(0);
        event.setCreatedAt(LocalDateTime.now());
        eventLogMapper.insert(event);
    }

    private String buildAuditedModelOutput(String content, String reasoningContent) {
        String safeContent = content == null ? "" : content;
        if (reasoningContent == null || reasoningContent.isBlank()) {
            return safeContent;
        }
        return "<think>\n" + reasoningContent.trim() + "\n</think>\n" + safeContent;
    }

    private LlmCompletionResponse buildPartialResponse(String providerCode,
                                                       String modelName,
                                                       List<LlmMessage> llmMessages,
                                                       String partialContent,
                                                       String partialReasoning,
                                                       long latencyMs,
                                                       String finishReason) {
        int promptChars = 0;
        if (llmMessages != null) {
            for (LlmMessage msg : llmMessages) {
                if (msg != null && msg.content() != null) {
                    promptChars += msg.content().length();
                }
            }
        }
        int promptTokens = Math.max(1, (promptChars + 1) / 2);
        int compChars = (partialContent == null ? 0 : partialContent.length())
                + (partialReasoning == null ? 0 : partialReasoning.length());
        int completionTokens = compChars > 0 ? Math.max(1, (compChars + 1) / 2) : 0;
        return new LlmCompletionResponse(
                partialContent == null ? "" : partialContent,
                promptTokens,
                completionTokens,
                promptTokens + completionTokens,
                providerCode == null ? "" : providerCode.trim(),
                modelName == null ? "" : modelName.trim(),
                finishReason,
                Math.max(1L, latencyMs),
                partialReasoning
        );
    }

    private static final class StreamProgressTracker {
        String providerCode;
        String modelName;
        final StringBuilder rawContent = new StringBuilder();
        final StringBuilder rawReasoning = new StringBuilder();

        void resetForCandidate(String providerCode, String modelName) {
            this.providerCode = providerCode;
            this.modelName = modelName;
            this.rawContent.setLength(0);
            this.rawReasoning.setLength(0);
        }

        boolean hasEmittedOrReceivedOutput() {
            return !rawContent.isEmpty() || !rawReasoning.isEmpty();
        }
    }

    private record StreamExecutionResult(
            LlmCompletionResponse response,
            boolean fallbackUsed,
            String providerCode,
            String modelName,
            String pendingReasoning,
            String pendingContent
    ) {
    }

    private static final class StreamComplianceBlockedException extends RuntimeException {
        final String providerCode;
        final String modelName;
        final boolean fallbackUsed;
        final String partialContent;
        final String partialReasoning;
        final int matchedCount;

        StreamComplianceBlockedException(String providerCode,
                                         String modelName,
                                         boolean fallbackUsed,
                                         String partialContent,
                                         String partialReasoning,
                                         int matchedCount) {
            super("STREAM_COMPLIANCE_BLOCKED");
            this.providerCode = providerCode;
            this.modelName = modelName;
            this.fallbackUsed = fallbackUsed;
            this.partialContent = partialContent;
            this.partialReasoning = partialReasoning;
            this.matchedCount = matchedCount;
        }
    }

    private AiConversationEntity resolveOrCreateConversation(AuthSubject subject,
                                                             AiChatRequest request,
                                                             AiGuardContext guardContext) {
        if (request.conversationId() != null) {
            return requireOwnedConversation(subject, request.conversationId());
        }
        AiConversationEntity created = new AiConversationEntity();
        created.setUserId(subject.userId());
        created.setDepartmentId(subject.departmentId() == null ? 0L : subject.departmentId());
        created.setTitle(truncate(guardContext.getSanitizedPrompt().replaceAll("\\s+", " ").trim(), 48));
        created.setProviderCode(request.providerCode() == null ? "" : request.providerCode().trim());
        created.setModelName(request.modelName() == null ? "" : request.modelName().trim());
        created.setMessageCount(0);
        conversationMapper.insert(created);
        return created;
    }

    private AiConversationEntity requireOwnedConversation(AuthSubject subject, Long conversationId) {
        AiConversationEntity entity = conversationMapper.selectById(conversationId);
        if (entity == null) {
            throw new BootFatherException(StandardErrorCode.RESOURCE_NOT_FOUND, "对话会话不存在: " + conversationId);
        }
        if (!subject.userId().equals(entity.getUserId())) {
            throw new BootFatherException(StandardErrorCode.AUTH_FORBIDDEN, "无权访问他人的 AI 对话会话");
        }
        return entity;
    }

    private List<LlmMessage> buildLlmMessages(Long conversationId, String systemPrompt, String sanitizedPrompt) {
        List<LlmMessage> result = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            result.add(LlmMessage.system(systemPrompt.trim()));
        }
        Page<AiMessageEntity> historyPage = messageMapper.selectPage(
                new Page<>(1, MAX_HISTORY_MESSAGES, false),
                new LambdaQueryWrapper<AiMessageEntity>()
                        .eq(AiMessageEntity::getConversationId, conversationId)
                        .orderByDesc(AiMessageEntity::getCreatedAt, AiMessageEntity::getId));
        List<AiMessageEntity> history = (historyPage != null && historyPage.getRecords() != null)
                ? historyPage.getRecords() : List.of();
        for (int i = history.size() - 1; i >= 0; i--) {
            AiMessageEntity item = history.get(i);
            result.add(new LlmMessage(item.getRole(), item.getContent()));
        }
        result.add(LlmMessage.user(sanitizedPrompt));
        return result;
    }

    private AiGuardContext buildGuardContext(AuthSubject subject, AiChatRequest request) {
        AiGuardContext ctx = new AiGuardContext();
        ctx.setTenantId(resolveTenantId(subject));
        ctx.setDepartmentId(subject.departmentId() == null ? 0L : subject.departmentId());
        ctx.setUserId(subject.userId());
        ctx.setUsername(subject.username());
        ctx.setOriginalPrompt(request.prompt());
        ctx.setSanitizedPrompt(request.prompt());
        ctx.setSystemPrompt(request.systemPrompt());
        int totalChars = request.prompt().length()
                + (request.systemPrompt() == null ? 0 : request.systemPrompt().length());
        int promptEstimate = Math.max(2, (totalChars + 1) / 2);
        int requestedCompletionReserve = (request.maxTokens() != null && request.maxTokens() > 0)
                ? Math.min(request.maxTokens(), 32_768) : 0;
        ctx.setEstimatedTokens(promptEstimate + requestedCompletionReserve);
        return ctx;
    }

    private LlmChatProvider findAdapter(String providerType) {
        for (LlmChatProvider provider : chatProviders) {
            if (provider.supports(providerType)) {
                return provider;
            }
        }
        return null;
    }

    private void validatePrompt(AiChatRequest request) {
        if (request == null || request.prompt() == null || request.prompt().isBlank()) {
            throw new BootFatherException(StandardErrorCode.BAD_REQUEST, "prompt 对话内容不能为空");
        }
    }

    private Long resolveTenantId(AuthSubject subject) {
        Long explicit = TenantContext.getExplicitTenantId();
        if (explicit != null) {
            return explicit;
        }
        return subject.tenantId() == null ? 0L : subject.tenantId();
    }

    private String currentOrNewTraceId() {
        String existing = TraceContext.currentTraceId();
        return (existing != null && !existing.isBlank()) ? existing : TraceContext.generateTraceId();
    }

    protected void sendSseEvent(SseEmitter emitter, String eventName, Object payload) throws IOException {
        String json = objectMapper.writeValueAsString(payload);
        emitter.send(SseEmitter.event().name(eventName).data(json));
    }

    private void sendSseEventUnchecked(SseEmitter emitter, String eventName, Object payload) {
        try {
            sendSseEvent(emitter, eventName, payload);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to emit SSE event [" + eventName + "]", ex);
        }
    }

    private AiConversationView toConversationView(AiConversationEntity entity) {
        return new AiConversationView(
                entity.getId(),
                entity.getTitle(),
                entity.getProviderCode(),
                entity.getModelName(),
                entity.getMessageCount() == null ? 0 : entity.getMessageCount(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private AiMessageView toMessageView(AiMessageEntity entity) {
        return new AiMessageView(
                entity.getId(),
                entity.getConversationId(),
                entity.getRole(),
                entity.getContent(),
                entity.getProviderCode(),
                entity.getModelName(),
                entity.getPromptTokens() == null ? 0 : entity.getPromptTokens(),
                entity.getCompletionTokens() == null ? 0 : entity.getCompletionTokens(),
                entity.getPiiRedactedCount() == null ? 0 : entity.getPiiRedactedCount(),
                entity.getCreatedAt()
        );
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private record ExecutionResult(LlmCompletionResponse response, boolean fallbackUsed) {
    }

    private record PersistedOutcome(Long assistantMessageId, Long eventLogId) {
    }

    private record PostGuardOutcome(
            LlmCompletionResponse response,
            boolean blocked,
            String blockedReason,
            String blockedCode,
            Long blockedEventLogId
    ) {
    }

    private record RagEnrichmentResult(
            String systemPrompt,
            List<RagCitation> citations,
            String vectorEngine
    ) {
    }

    public record CreateConversationCommand(String title, String providerCode, String modelName) {
    }

    public record AiChatRequest(
            Long conversationId,
            String prompt,
            String systemPrompt,
            String providerCode,
            String modelName,
            Double temperature,
            Integer maxTokens,
            List<Long> kbIds
    ) {
        public AiChatRequest(Long conversationId,
                             String prompt,
                             String systemPrompt,
                             String providerCode,
                             String modelName,
                             Double temperature,
                             Integer maxTokens) {
            this(conversationId, prompt, systemPrompt, providerCode, modelName, temperature, maxTokens, null);
        }
    }

    public record AiChatReply(
            Long conversationId,
            Long messageId,
            Long eventLogId,
            String content,
            String providerCode,
            String modelName,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            int piiRedactedCount,
            boolean fallbackUsed,
            long latencyMs,
            String guardSummary,
            String traceId,
            List<RagCitation> citations,
            String reasoningContent
    ) {
        public AiChatReply(Long conversationId,
                           Long messageId,
                           Long eventLogId,
                           String content,
                           String providerCode,
                           String modelName,
                           int promptTokens,
                           int completionTokens,
                           int totalTokens,
                           int piiRedactedCount,
                           boolean fallbackUsed,
                           long latencyMs,
                           String guardSummary,
                           String traceId) {
            this(conversationId, messageId, eventLogId, content, providerCode, modelName,
                    promptTokens, completionTokens, totalTokens, piiRedactedCount,
                    fallbackUsed, latencyMs, guardSummary, traceId, List.of(), null);
        }
    }

    public record AiConversationView(
            Long id,
            String title,
            String providerCode,
            String modelName,
            int messageCount,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record AiMessageView(
            Long id,
            Long conversationId,
            String role,
            String content,
            String providerCode,
            String modelName,
            int promptTokens,
            int completionTokens,
            int piiRedactedCount,
            LocalDateTime createdAt
    ) {
    }
}
