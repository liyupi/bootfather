package com.bootfather.core.framework.exception;

import com.bootfather.core.framework.api.ApiResponse;
import com.bootfather.core.framework.api.ErrorCode;
import com.bootfather.core.framework.api.StandardErrorCode;
import jakarta.validation.ConstraintViolationException;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常统一转换处理器。
 *
 * <p>为何设置低优先级（{@code LOWEST_PRECEDENCE}）：允许 {@code core-auth} 等子模块注册更高优先级的
 * 专属异常处理器（例如拦截 Sa-Token 鉴权异常），其余异常兜底归口至此，且绝不向外泄露内部堆栈细节。</p>
 *
 * <p>为何显式清除 {@link HandlerMapping#PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE} 并指定
 * {@link MediaType#APPLICATION_JSON}：当 {@code produces = text/event-stream} 的 SSE 端点在建流前抛出业务/限流/鉴权异常时，
 * 避免 Spring MVC 按 {@code text/event-stream} 协商序列化 {@link ApiResponse} 失败而降级为裸 HTTP 500。</p>
 */
@Order(Ordered.LOWEST_PRECEDENCE)
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BootFatherException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(BootFatherException ex) {
        ErrorCode code = ex.getErrorCode();
        log.warn("Business exception [{}]: {}", code.code(), ex.getMessage());
        return jsonError(code.httpStatus(), ApiResponse.fail(code, ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(MethodArgumentNotValidException ex) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("; "));
        return jsonError(StandardErrorCode.VALIDATION_FAILED.httpStatus(),
                ApiResponse.fail(StandardErrorCode.VALIDATION_FAILED, detail));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(ConstraintViolationException ex) {
        String detail = ex.getConstraintViolations().stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .collect(Collectors.joining("; "));
        return jsonError(StandardErrorCode.VALIDATION_FAILED.httpStatus(),
                ApiResponse.fail(StandardErrorCode.VALIDATION_FAILED, detail));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Void>> handleHandlerMethodValidation(HandlerMethodValidationException ex) {
        String detail = ex.getAllErrors().stream()
                .map(err -> err.getDefaultMessage() == null ? "参数校验失败" : err.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return jsonError(StandardErrorCode.VALIDATION_FAILED.httpStatus(),
                ApiResponse.fail(StandardErrorCode.VALIDATION_FAILED,
                        detail.isBlank() ? "参数校验失败" : detail));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class, MultipartException.class, ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class, IllegalArgumentException.class})
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception ex) {
        log.debug("Invalid request payload: {}", ex.getMessage());
        String safeMessage;
        if (ex instanceof MissingServletRequestParameterException missingParam) {
            safeMessage = "缺少必填请求参数: " + missingParam.getParameterName();
        } else if (ex instanceof MissingServletRequestPartException missingPart) {
            safeMessage = "缺少必填上传文件字段: " + missingPart.getRequestPartName();
        } else if (ex instanceof MethodArgumentTypeMismatchException typeMismatch) {
            safeMessage = "请求参数类型不合法: " + typeMismatch.getName();
        } else if (ex instanceof HttpMessageNotReadableException) {
            safeMessage = "请求体 JSON 格式错误或字段类型不匹配";
        } else if (ex instanceof MultipartException) {
            safeMessage = "文件上传请求格式不合法或超出大小限制";
        } else {
            safeMessage = "请求参数格式非法，请检查后重试";
        }
        return jsonError(StandardErrorCode.BAD_REQUEST.httpStatus(),
                ApiResponse.fail(StandardErrorCode.BAD_REQUEST, safeMessage));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex) {
        return jsonError(StandardErrorCode.METHOD_NOT_ALLOWED.httpStatus(),
                ApiResponse.fail(StandardErrorCode.METHOD_NOT_ALLOWED,
                        "不支持该 HTTP 请求方法: " + ex.getMethod()));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex) {
        return jsonError(StandardErrorCode.UNSUPPORTED_MEDIA_TYPE.httpStatus(),
                ApiResponse.fail(StandardErrorCode.UNSUPPORTED_MEDIA_TYPE, ex.getMessage()));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoResourceFoundException ex) {
        return jsonError(StandardErrorCode.RESOURCE_NOT_FOUND.httpStatus(),
                ApiResponse.fail(StandardErrorCode.RESOURCE_NOT_FOUND, "未找到目标路径: " + ex.getResourcePath()));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicateKey(DuplicateKeyException ex) {
        log.warn("Duplicate key conflict: {}", ex.getMessage());
        return jsonError(StandardErrorCode.RESOURCE_CONFLICT.httpStatus(),
                ApiResponse.fail(StandardErrorCode.RESOURCE_CONFLICT, "目标资源已存在或编码冲突，请刷新重试"));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        log.warn("Multipart upload exceeded limit: {}", ex.getMessage());
        return jsonError(HttpStatus.PAYLOAD_TOO_LARGE.value(),
                ApiResponse.fail(StandardErrorCode.BAD_REQUEST, "上传文件大小超出系统限制"));
    }

    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public ResponseEntity<Void> handleAsyncRequestNotUsable(AsyncRequestNotUsableException ex) {
        // SSE/长连接客户端主动刷新或断网时属于正常现象，静默记录 debug 且不再尝试向已断流写入 JSON
        log.debug("Async/SSE client disconnected: {}", ex.getMessage());
        return null;
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnhandledException(Exception ex) {
        log.error("Unhandled system exception", ex);
        return jsonError(StandardErrorCode.INTERNAL_ERROR.httpStatus(),
                ApiResponse.fail(StandardErrorCode.INTERNAL_ERROR));
    }

    private ResponseEntity<ApiResponse<Void>> jsonError(int status, ApiResponse<Void> body) {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            servletAttrs.getRequest().removeAttribute(HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE);
        }
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private String formatFieldError(FieldError error) {
        return error.getField() + ": " + (error.getDefaultMessage() == null ? "invalid" : error.getDefaultMessage());
    }
}
