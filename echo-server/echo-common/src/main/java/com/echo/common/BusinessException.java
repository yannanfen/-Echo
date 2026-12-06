package com.echo.common;

/** 业务异常：带错误码与可重试标记，全局异常处理器据此返回对应 HTTP 状态。 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    private final boolean retryable;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.message(), false);
    }

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, false);
    }

    public BusinessException(ErrorCode errorCode, String message, boolean retryable) {
        super(message);
        this.errorCode = errorCode;
        this.retryable = retryable;
    }

    /** 保留底层异常便于在日志里看到真正原因（对外的 message 仍然只有业务口径）。 */
    public BusinessException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.retryable = false;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public boolean retryable() {
        return retryable;
    }
}