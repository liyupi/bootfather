package com.bootfather.core.auth.satoken;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.exception.NotRoleException;
import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.StandardErrorCode;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Sa-Token 认证与越权异常高优先级转换器（将框架异常映射为统一 {@link ApiResponse} 错误码）。
 *
 * <p>显式清除 {@link HandlerMapping#PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE} 并指定
 * {@link MediaType#APPLICATION_JSON}，确保 SSE 端点（{@code Accept: text/event-stream}）未登录或越权时
 * 准确返回 401/403 JSON 而非协商失败的 HTTP 500。</p>
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RestControllerAdvice
public class AuthExceptionHandler {

    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotLogin(NotLoginException ex) {
        clearProducibleMediaTypes();
        return ResponseEntity.status(StandardErrorCode.AUTH_UNAUTHORIZED.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(StandardErrorCode.AUTH_UNAUTHORIZED, "请先登录后再访问受保护资源"));
    }

    @ExceptionHandler({NotPermissionException.class, NotRoleException.class})
    public ResponseEntity<ApiResponse<Void>> handleForbidden(Exception ex) {
        clearProducibleMediaTypes();
        return ResponseEntity.status(StandardErrorCode.AUTH_FORBIDDEN.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(StandardErrorCode.AUTH_FORBIDDEN, "权限不足，操作已被拒绝"));
    }

    private void clearProducibleMediaTypes() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            servletAttrs.getRequest().removeAttribute(HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE);
        }
    }
}
