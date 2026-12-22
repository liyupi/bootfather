package com.bootfather.core.framework.exception;

import com.bootfather.core.framework.api.ErrorCode;

/**
 * BootFather 统一可预期业务异常基类。
 */
public class BootFatherException extends RuntimeException {

    private final ErrorCode errorCode;

    /**
     * 使用标准错误码默认消息构造异常。
     *
     * @param errorCode 错误码契约
     */
    public BootFatherException(ErrorCode errorCode) {
        super(errorCode.defaultMessage());
        this.errorCode = errorCode;
    }

    /**
     * 使用错误码与精准业务说明构造异常。
     *
     * @param errorCode 错误码契约
     * @param message   精准可读错误描述
     */
    public BootFatherException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    /**
     * 携带底层根因异常构造。
     *
     * @param errorCode 错误码契约
     * @param message   可读描述
     * @param cause     原始异常
     */
    public BootFatherException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
