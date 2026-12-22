package com.bootfather.core.framework.monitor;

import com.bootfather.core.framework.trace.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * API 请求延迟与慢接口观测过滤器（紧随 {@code TraceIdFilter} 之后执行，采集全链路真实耗时）。
 *
 * <p>为何跳过 SSE 长连接流（如 {@code /stream} 与 {@code text/event-stream}）：
 * SSE 连接按设计保持分钟级长驻，若纳入慢接口统计会产生误报噪声。</p>
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class ApiPerformanceTrackingFilter extends OncePerRequestFilter {

    private final RuntimePerformanceTracker tracker;

    public ApiPerformanceTrackingFilter(RuntimePerformanceTracker tracker) {
        this.tracker = tracker;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null || !uri.startsWith("/api/")) {
            return true;
        }
        if (uri.endsWith("/stream")) {
            return true;
        }
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains(MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long startNanos = System.nanoTime();
        boolean threw = false;
        try {
            filterChain.doFilter(request, response);
        } catch (Throwable ex) {
            threw = true;
            throw ex;
        } finally {
            String contentType = response.getContentType();
            boolean isSseResponse = contentType != null && contentType.contains(MediaType.TEXT_EVENT_STREAM_VALUE);
            if (!isSseResponse) {
                long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
                int status = threw ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR : response.getStatus();
                Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                String trackedPath = (pattern instanceof String p && !p.isBlank())
                        ? p : request.getRequestURI();
                tracker.recordApi(request.getMethod(), trackedPath, status, durationMs, TraceContext.currentTraceId());
            }
        }
    }
}
