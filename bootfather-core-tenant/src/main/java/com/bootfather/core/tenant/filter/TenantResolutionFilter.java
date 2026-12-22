package com.bootfather.core.tenant.filter;

import com.bootfather.core.auth.model.AuthSubject;
import com.bootfather.core.auth.satoken.AuthContextHelper;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.ErrorCode;
import com.bootfather.core.framework.api.StandardErrorCode;
import com.bootfather.core.framework.exception.BootFatherException;
import com.bootfather.core.framework.seam.TenantLifecycleSeam;
import com.bootfather.core.tenant.config.TenantProperties;
import com.bootfather.core.tenant.context.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * 多租户上下文解析、停用/到期状态强制校验与跨租户伪造攻击拦截过滤器。
 *
 * <p>为何设置 {@code @Order(-50)}：
 * 必须位于 {@code SaTokenContextFilterForJakartaServlet}（{@code -104}）之后，以确保此处调用
 * {@link AuthContextHelper#currentSubject()} 能准确读取已验签会话主体；同时位于业务 Controller 之前，
 * 并在 {@code finally} 中强制清理 {@link TenantContext}。</p>
 */
@Order(-50)
public class TenantResolutionFilter extends OncePerRequestFilter {

    private final TenantProperties properties;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider;

    public TenantResolutionFilter(TenantProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, null);
    }

    public TenantResolutionFilter(TenantProperties properties,
                                  ObjectMapper objectMapper,
                                  ObjectProvider<TenantLifecycleSeam> tenantLifecycleProvider) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.tenantLifecycleProvider = tenantLifecycleProvider;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Long headerTenantId = null;
        String rawHeader = request.getHeader(properties.getHeaderName());
        if (rawHeader != null && !rawHeader.isBlank()) {
            try {
                headerTenantId = Long.parseLong(rawHeader.trim());
                if (headerTenantId < 0L) {
                    writeError(response, StandardErrorCode.TENANT_MISSING, "租户请求头不能为负数");
                    return;
                }
            } catch (NumberFormatException ex) {
                writeError(response, StandardErrorCode.TENANT_MISSING,
                        "无效的租户请求头格式: " + properties.getHeaderName());
                return;
            }
        }

        Long resolvedTenantId = properties.getDefaultTenantId();
        Optional<AuthSubject> subjectOpt = AuthContextHelper.currentSubject();
        if (subjectOpt.isEmpty() && AuthContextHelper.isLoggedIn() && shouldRejectSubjectlessLogin(request)) {
            // Fail-Closed：Token 仍有效但 Session 主体快照缺失（如滚动升级反序列化或 Redis 淘汰）时，
            // 严禁回退信任外部 X-Tenant-Id 请求头导致跨租户越权，必须立即拒绝并要求重新登录。
            writeError(response, StandardErrorCode.AUTH_UNAUTHORIZED, "会话主体已失效，请重新登录");
            return;
        }
        if (subjectOpt.isPresent()) {
            AuthSubject subject = subjectOpt.get();
            long subjectTenant = subject.tenantId() == null ? 0L : subject.tenantId();
            if (subjectTenant != 0L) {
                // 非平台级租户用户绝对禁止通过伪造请求头访问其他租户数据
                if (headerTenantId != null && !headerTenantId.equals(subjectTenant)) {
                    writeError(response, StandardErrorCode.TENANT_ISOLATION_VIOLATION,
                            "检测到跨租户请求头伪造（会话租户=" + subjectTenant + "，请求头租户=" + headerTenantId + "）");
                    return;
                }
                resolvedTenantId = subjectTenant;
            } else if (headerTenantId != null && !headerTenantId.equals(0L)) {
                boolean isPlatformSuperAdmin = subject.roles() != null && subject.roles().contains("SUPER_ADMIN");
                if (!isPlatformSuperAdmin) {
                    writeError(response, StandardErrorCode.TENANT_ISOLATION_VIOLATION,
                            "仅平台超级管理员允许跨租户切换检视数据");
                    return;
                }
                resolvedTenantId = headerTenantId;
            } else {
                resolvedTenantId = 0L;
            }
        } else if (headerTenantId != null) {
            resolvedTenantId = headerTenantId;
        }

        TenantContext.setTenantId(resolvedTenantId);
        try {
            // 对受租户作用域约束的业务请求实时校验目标租户启用态与有效期，防止已停用租户继续凭旧 Token 调用接口
            if (shouldEnforceTenantActive(request, subjectOpt.isPresent(), headerTenantId != null)) {
                TenantLifecycleSeam lifecycleSeam = tenantLifecycleProvider != null
                        ? tenantLifecycleProvider.getIfAvailable()
                        : null;
                if (lifecycleSeam != null) {
                    try {
                        lifecycleSeam.assertTenantActive(resolvedTenantId);
                    } catch (BootFatherException ex) {
                        writeError(response, ex.getErrorCode(), ex.getMessage());
                        return;
                    }
                }
            }
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private boolean shouldRejectSubjectlessLogin(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null || uri.isBlank() || !uri.startsWith("/api/")) {
            return false;
        }
        return !(uri.startsWith("/api/v1/public/")
                || uri.equals("/api/v1/public")
                || uri.startsWith("/api/v1/pay/webhooks")
                || uri.equals("/api/v1/auth/captcha")
                || uri.equals("/api/v1/auth/login")
                || uri.equals("/api/v1/auth/logout"));
    }

    private boolean shouldEnforceTenantActive(HttpServletRequest request,
                                              boolean authenticated,
                                              boolean explicitTenantHeader) {
        if (!authenticated && !explicitTenantHeader) {
            return false;
        }
        String uri = request.getRequestURI();
        if (uri == null || uri.isBlank()) {
            return false;
        }
        if (uri.startsWith("/api/v1/public/")
                || uri.equals("/api/v1/public")
                || uri.startsWith("/actuator")
                || uri.startsWith("/api/v1/tenants")
                || uri.startsWith("/v3/api-docs")
                || uri.startsWith("/scalar")
                || uri.startsWith("/swagger-ui")
                || uri.equals("/api/v1/auth/captcha")
                || uri.equals("/api/v1/auth/login")
                || uri.equals("/api/v1/auth/logout")) {
            return false;
        }
        return uri.startsWith("/api/");
    }

    private void writeError(HttpServletResponse response, ErrorCode code, String msg) throws IOException {
        response.setStatus(code.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.fail(code, msg)));
    }
}
