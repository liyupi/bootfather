package com.bootfather.core.framework.api;

/**
 * 统一错误码契约接口，允许业务或扩展插件模块定义专属领域错误码而不污染全局枚举。
 */
public interface ErrorCode {

    /**
     * 稳定机器可读错误码（例如 {@code 0}、{@code A0100}、{@code B0101}）。
     *
     * @return 错误码字符串
     */
    String code();

    /**
     * 面向用户或调用方的默认中文提示语。
     *
     * @return 默认错误描述
     */
    String defaultMessage();

    /**
     * 对应建议返回的 HTTP 状态码。
     *
     * @return HTTP 状态码
     */
    int httpStatus();
}
