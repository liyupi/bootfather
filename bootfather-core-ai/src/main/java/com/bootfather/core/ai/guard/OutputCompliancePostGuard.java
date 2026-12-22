package com.bootfather.core.ai.guard;

import com.bootfather.core.ai.seam.LlmCompletionResponse;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.SensitiveWordFilterSeam;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 第四道防线（Post-Guard，order = 100）：大模型输出内容合规审查护栏。
 *
 * <p>通过框架层 {@link SensitiveWordFilterSeam} 能力缝隙零耦合复用企业敏感词 DFA 词库：
 * <ul>
 *   <li>命中 {@code BLOCK} 级高危词时记录护栏拦截裁决并抛出 {@link StandardErrorCode#AI_GUARD_BLOCKED}；</li>
 *   <li>命中 {@code REPLACE} 级敏感词时将脱敏文本回写至 {@link AiGuardContext#setSanitizedOutput(String)}
 *       供网关统一落库与安全返回；</li>
 *   <li>未配置敏感词实现或输出洁净时零侵入放行。</li>
 * </ul>
 * </p>
 */
@Component
public class OutputCompliancePostGuard implements AiGuardInterceptor {

    public static final int ORDER = 100;

    private final ObjectProvider<SensitiveWordFilterSeam> sensitiveWordFilterProvider;
    /** 缓存已解析的敏感词缝隙单例，避免高并发虚拟线程每次调用重复争抢 BeanFactory 类型索引锁。 */
    private volatile SensitiveWordFilterSeam cachedFilter;
    private volatile boolean filterResolved;

    public OutputCompliancePostGuard(ObjectProvider<SensitiveWordFilterSeam> sensitiveWordFilterProvider) {
        this.sensitiveWordFilterProvider = sensitiveWordFilterProvider;
    }

    /**
     * 供 {@code AiGatewayService} 在 SSE 流式输出期间执行实时滑窗合规检查时复用同一敏感词词库。
     *
     * @return 当前激活的敏感词过滤缝隙（未配置返回 {@code null}）
     */
    public SensitiveWordFilterSeam activeFilter() {
        if (!filterResolved) {
            cachedFilter = sensitiveWordFilterProvider == null ? null : sensitiveWordFilterProvider.getIfAvailable();
            filterResolved = true;
        }
        return cachedFilter;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void preExecute(AiGuardContext context) {
        // Post-Guard 仅在模型生成输出后执行，前置阶段直接放行
    }

    @Override
    public void postExecute(AiGuardContext context, LlmCompletionResponse response) {
        if (context == null || response == null) {
            return;
        }
        boolean hasContent = response.content() != null && !response.content().isBlank();
        boolean hasReasoning = response.reasoningContent() != null && !response.reasoningContent().isBlank();
        if (!hasContent && !hasReasoning) {
            return;
        }
        SensitiveWordFilterSeam filter = activeFilter();
        if (filter == null) {
            return;
        }
        SensitiveWordFilterSeam.SensitiveCheckResult contentResult = hasContent
                ? filter.inspect(response.content()) : null;
        SensitiveWordFilterSeam.SensitiveCheckResult reasoningResult = hasReasoning
                ? filter.inspect(response.reasoningContent()) : null;

        boolean contentBlocked = contentResult != null && contentResult.hasMatches() && contentResult.blockAction();
        boolean reasoningBlocked = reasoningResult != null && reasoningResult.hasMatches() && reasoningResult.blockAction();
        int totalMatches = (contentResult != null && contentResult.hasMatches() ? contentResult.matchedWords().size() : 0)
                + (reasoningResult != null && reasoningResult.hasMatches() ? reasoningResult.matchedWords().size() : 0);

        if (contentBlocked || reasoningBlocked) {
            context.addDecision("OUTPUT_COMPLIANCE:BLOCKED(" + totalMatches + ")");
            context.setSanitizedOutput("[合规拦截] 模型输出触发平台敏感词阻断策略，已自动屏蔽。");
            throw new BootFatherException(StandardErrorCode.AI_GUARD_BLOCKED,
                    "模型输出触发企业敏感词合规拦截策略，已自动阻断");
        }
        if (totalMatches == 0) {
            context.addDecision("OUTPUT_COMPLIANCE:PASS");
            return;
        }
        if (contentResult != null && contentResult.hasMatches()) {
            context.setSanitizedOutput(contentResult.sanitized());
        }
        if (reasoningResult != null && reasoningResult.hasMatches()) {
            context.setSanitizedReasoningOutput(reasoningResult.sanitized());
        }
        context.addDecision("OUTPUT_COMPLIANCE:REDACTED(" + totalMatches + ")");
    }
}
