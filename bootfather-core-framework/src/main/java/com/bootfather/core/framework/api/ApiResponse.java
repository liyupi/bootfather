package com.bootfather.core.framework.api;

import com.bootfather.core.framework.trace.TraceContext;
import java.time.Instant;

/**
 * OpenAPI 3.1 统一标准响应封装体。
 *
 * <p>每次响应均自动附带当前链路 {@code traceId} 与服务端 UTC 时间戳，
 * 便于前端排障、审计日志关联及多语言 SDK 契约生成。</p>
 *
 * @param code      业务状态码（{@code "0"} 表示成功）
 * @param message   可读提示信息
 * @param data      业务载荷，失败时通常为 {@code null}
 * @param traceId   全链路追踪标识
 * @param timestamp 服务端响应时间（ISO-8601 UTC）
 * @param <T>       载荷数据类型
 */
public record ApiResponse<T>(
        String code,
        String message,
        T data,
        String traceId,
        Instant timestamp
) {

    /**
     * 构造无载荷成功响应。
     *
     * @param <T> 目标类型
     * @return 成功响应体
     */
    public static <T> ApiResponse<T> ok() {
        return ok(null);
    }

    /**
     * 构造带业务数据的成功响应。
     *
     * @param data 业务数据
     * @param <T>  数据类型
     * @return 成功响应体
     */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(
                StandardErrorCode.OK.code(),
                StandardErrorCode.OK.defaultMessage(),
                data,
                TraceContext.currentTraceId(),
                Instant.now()
        );
    }

    /**
     * 基于错误码枚举构造失败响应。
     *
     * @param errorCode 错误码定义
     * @param <T>       目标类型
     * @return 失败响应体
     */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.defaultMessage());
    }

    /**
     * 基于错误码与自定义提示构造失败响应。
     *
     * @param errorCode 错误码定义
     * @param message   覆盖默认消息的精准提示
     * @param <T>       目标类型
     * @return 失败响应体
     */
    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String message) {
        String resolvedMessage = (message == null || message.isBlank()) ? errorCode.defaultMessage() : message;
        return new ApiResponse<>(
                errorCode.code(),
                resolvedMessage,
                null,
                TraceContext.currentTraceId(),
                Instant.now()
        );
    }

    /**
     * 判断当前响应是否代表业务成功。
     *
     * @return 成功返回 {@code true}
     */
    public boolean isSuccess() {
        return StandardErrorCode.OK.code().equals(code);
    }
}
