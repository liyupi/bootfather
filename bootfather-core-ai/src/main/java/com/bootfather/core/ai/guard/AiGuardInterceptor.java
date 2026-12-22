package com.bootfather.core.ai.guard;

import com.bootfather.core.ai.seam.LlmCompletionResponse;

/**
 * AI 安全与治理护栏拦截器契约（借鉴 Harness 护栏瀑布流设计）。
 *
 * <p>各实现按 {@link #order()} 升序依次执行 {@link #preExecute(AiGuardContext)}，
 * 任一护栏抛出业务异常即立即熔断请求，禁止未经审计或包含越权/注入/超额的文本触达上游模型。</p>
 */
public interface AiGuardInterceptor {

    /**
     * 护栏执行顺序（数值越小越早执行）。
     *
     * @return 顺序值
     */
    int order();

    /**
     * 模型调用前置检查或脱敏改写。
     *
     * @param context 可变护栏上下文
     */
    void preExecute(AiGuardContext context);

    /**
     * 模型调用后置校验或合规审计钩子（默认空实现）。
     *
     * @param context  可变护栏上下文
     * @param response 模型最终输出响应
     */
    default void postExecute(AiGuardContext context, LlmCompletionResponse response) {
        // default no-op
    }
}
