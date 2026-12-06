package com.echo.web;

import com.echo.common.ApiResponse;
import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 所有异常统一成 ApiResponse：前端只看 code，日志里带 traceId 定位。 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> onBusiness(BusinessException e) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        log.warn("业务异常 code={} msg={} traceId={}", e.errorCode().code(), e.getMessage(), traceId);
        return ResponseEntity.status(httpStatusOf(e.errorCode()))
                .body(ApiResponse.fail(e.errorCode(), e.getMessage(), traceId));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> onIllegalArgument(IllegalArgumentException e) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(ErrorCode.BAD_REQUEST, e.getMessage(), traceId));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> onUnexpected(Exception e) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        log.error("未预期异常 traceId={}", traceId, e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.fail(ErrorCode.INTERNAL, ErrorCode.INTERNAL.message(), traceId));
    }

    private static HttpStatus httpStatusOf(ErrorCode code) {
        return switch (code.code() / 1000) {
            case 1 -> switch (code) {
                case NOT_FOUND, BLOB_NOT_FOUND -> HttpStatus.NOT_FOUND;
                case CONFLICT, JOB_NOT_CLAIMABLE, JOB_LEASE_LOST, JOB_EXHAUSTED -> HttpStatus.CONFLICT;
                case UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
                case FILE_TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
                case UNSUPPORTED_MEDIA -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
                default -> HttpStatus.BAD_REQUEST;
            };
            case 2 -> HttpStatus.CONFLICT;
            case 3 -> HttpStatus.SERVICE_UNAVAILABLE;
            case 4 -> HttpStatus.INTERNAL_SERVER_ERROR;
            case 5 -> HttpStatus.INTERNAL_SERVER_ERROR;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }
}