package com.echo.common;

/** 统一响应体。成功 code=0。 */
public record ApiResponse<T>(int code, String message, T data, String traceId) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data, null);
    }

    public static <T> ApiResponse<T> ok(T data, String traceId) {
        return new ApiResponse<>(0, "ok", data, traceId);
    }

    public static <T> ApiResponse<T> fail(ErrorCode code, String message, String traceId) {
        return new ApiResponse<>(code.code(), message == null ? code.message() : message, null, traceId);
    }
}