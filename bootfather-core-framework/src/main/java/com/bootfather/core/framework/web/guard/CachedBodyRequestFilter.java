package com.bootfather.core.framework.web.guard;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 面向 JSON / 纯文本写请求的轻量级请求体缓存过滤器（支撑 {@link RepeatSubmit} 按载荷哈希区分不同业务提交）。
 *
 * <p>严格跳过 {@code multipart/*}、{@code application/x-www-form-urlencoded} 与超过 1MB 的大包：
 * 避免影响大文件上传或流式吞吐，并防止在真实 Tomcat 容器下提前读尽表单 {@code InputStream}
 * 导致 {@code @RequestParam Map}（如支付宝官方表单回调）解析为空。</p>
 */
@Order(-30)
public class CachedBodyRequestFilter extends OncePerRequestFilter {

    private static final Set<String> CACHEABLE_METHODS = Set.of("POST", "PUT", "PATCH");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!shouldCacheBody(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        CachedBodyHttpServletRequest wrapped = new CachedBodyHttpServletRequest(request);
        filterChain.doFilter(wrapped, response);
    }

    private boolean shouldCacheBody(HttpServletRequest request) {
        if (request instanceof CachedBodyHttpServletRequest) {
            return false;
        }
        String method = request.getMethod();
        if (method == null || !CACHEABLE_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return false;
        }
        long contentLength = request.getContentLengthLong();
        if (contentLength > CachedBodyHttpServletRequest.MAX_CACHED_BYTES) {
            return false;
        }
        String contentType = request.getContentType();
        if (contentType == null || contentType.isBlank()) {
            return false;
        }
        String lower = contentType.toLowerCase(Locale.ROOT);
        if (lower.startsWith("multipart/") || lower.startsWith("application/octet-stream")) {
            return false;
        }
        return lower.contains("application/json")
                || lower.contains("+json")
                || lower.contains("text/plain");
    }
}
