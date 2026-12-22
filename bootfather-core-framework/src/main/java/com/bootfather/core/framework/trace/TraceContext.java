package com.bootfather.core.framework.trace;

import java.util.UUID;
import org.slf4j.MDC;

/**
 * 请求链路 TraceId 上下文工具（同时桥接 SLF4J MDC，确保日志与 HTTP 响应头中的 TraceId 一致）。
 */
public final class TraceContext {

    /** SLF4J MDC 键名。 */
    public static final String MDC_TRACE_ID_KEY = "traceId";

    /** HTTP 请求与响应头名称。 */
    public static final String HEADER_TRACE_ID = "X-Trace-Id";

    private TraceContext() {
    }

    /**
     * 生成紧凑的 16 位十六进制 TraceId。
     *
     * @return 新链路标识
     */
    public static String generateTraceId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /**
     * 获取当前线程绑定的 TraceId；若非 HTTP 入口（如定时任务或异步事件），按需返回 {@code null}。
     *
     * @return 当前 TraceId
     */
    public static String currentTraceId() {
        return MDC.get(MDC_TRACE_ID_KEY);
    }

    /**
     * 绑定 TraceId 至当前 MDC 上下文。
     *
     * @param traceId 合法链路标识
     */
    public static void bind(String traceId) {
        MDC.put(MDC_TRACE_ID_KEY, traceId);
    }

    /**
     * 清理当前线程 MDC 中的 TraceId，防止线程池或虚拟线程上下文泄漏。
     */
    public static void clear() {
        MDC.remove(MDC_TRACE_ID_KEY);
    }
}
