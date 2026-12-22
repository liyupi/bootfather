package com.bootfather.core.auth.security;

import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.StandardErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * URL 路径规范化防绕过与安全响应头过滤器（吸收 CVE-2026-82533 鉴权绕过教训）。
 *
 * <p>为何必须在 Sa-Token 路由匹配前拦截：
 * 攻击者常利用矩阵参数（{@code ;jsessionid=}）、双斜杠（{@code //}）、路径穿越（{@code ..}）或编码斜杠
 * （{@code %2f} / {@code %2e} / {@code %5c}）制造 Servlet 容器与鉴权拦截器的路径解析差异从而绕过鉴权；
 * 本过滤器在最外层直接拒绝所有畸形路径，并对携带 Origin 的写请求执行来源校验。</p>
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class PathNormalizationSecurityFilter extends OncePerRequestFilter {

    private static final Set<String> STATE_CHANGING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final SecurityBaselineProperties properties;
    private final ObjectMapper objectMapper;

    public PathNormalizationSecurityFilter(SecurityBaselineProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        applySecurityHeaders(response);

        String rawUri = request.getRequestURI();
        if (isSuspiciousPath(rawUri)) {
            writeError(response, StandardErrorCode.AUTH_FORBIDDEN, "检测到非规范化或可疑绕过路径，请求已拒绝");
            return;
        }

        if (properties.isEnforceOriginCheck() && STATE_CHANGING_METHODS.contains(request.getMethod())) {
            String origin = request.getHeader("Origin");
            if (origin != null && !origin.isBlank() && !isAllowedOrigin(origin, request)) {
                writeError(response, StandardErrorCode.AUTH_FORBIDDEN, "非授权跨站来源 Origin: " + origin);
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    /**
     * 判断原始 URI 是否包含常见路由鉴权绕过特征。
     *
     * @param rawUri 原始请求 URI
     * @return 存在风险返回 {@code true}
     */
    public static boolean isSuspiciousPath(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) {
            return false;
        }
        String lower = rawUri.toLowerCase(Locale.ROOT);
        return lower.contains("..")
                || lower.contains("//")
                || lower.contains(";")
                || lower.contains("\\")
                || lower.contains("%2e")
                || lower.contains("%2f")
                || lower.contains("%5c")
                || lower.contains("%00")
                || lower.contains("%3b");
    }

    private boolean isAllowedOrigin(String origin, HttpServletRequest request) {
        String scheme = request.getScheme();
        int port = request.getServerPort();
        boolean isDefaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        String expectedSameOrigin = scheme + "://" + request.getServerName()
                + (isDefaultPort ? "" : ":" + port);
        if (origin.equalsIgnoreCase(expectedSameOrigin)) {
            return true;
        }
        return properties.getAllowedOrigins().stream()
                .anyMatch(allowed -> allowed.equalsIgnoreCase(origin));
    }

    private void applySecurityHeaders(HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("X-XSS-Protection", "0");
    }

    private void writeError(HttpServletResponse response, StandardErrorCode code, String msg) throws IOException {
        response.setStatus(code.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.fail(code, msg)));
    }
}
