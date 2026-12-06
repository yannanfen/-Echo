package com.echo.common;

/**
 * 错误码分区：1xxx 入参、2xxx 任务、3xxx 模型、4xxx 存储、5xxx 检索。
 * 前端只认 code，不认 message（message 给人看，可能被改写）。
 */
public enum ErrorCode {

    BAD_REQUEST(1001, "参数不合法"),
    FILE_TOO_LARGE(1002, "文件超过大小限制"),
    UNSUPPORTED_MEDIA(1003, "不支持的音频格式"),
    BAD_CHUNK(1004, "分片校验未通过"),
    NOT_FOUND(1005, "资源不存在"),
    CONFLICT(1006, "资源状态冲突"),
    UNAUTHORIZED(1007, "未授权"),

    JOB_NOT_CLAIMABLE(2001, "任务不可领取"),
    JOB_LEASE_LOST(2002, "任务租约已丢失"),
    JOB_EXHAUSTED(2003, "任务重试次数用尽"),

    LLM_UNAVAILABLE(3001, "模型服务不可用"),
    LLM_TIMEOUT(3002, "模型调用超时"),
    LLM_BAD_OUTPUT(3003, "模型输出无法解析"),
    BUDGET_EXCEEDED(3004, "超出预算"),
    NO_PROVIDER(3005, "没有可用的模型提供方"),

    MEDIA_UNREADABLE(1008, "音频无法解码或文件已损坏"),
    ASR_FAILED(3006, "语音识别失败"),
    DIARIZE_FAILED(3007, "说话人分离失败"),

    BLOB_WRITE_FAILED(4001, "文件写入失败"),
    BLOB_READ_FAILED(4002, "文件读取失败"),
    BLOB_NOT_FOUND(4003, "文件不存在"),
    DISK_FULL(4004, "磁盘空间不足"),
    STORAGE_ERROR(4005, "存储操作失败"),

    SEARCH_FAILED(5001, "检索失败"),
    INDEX_FAILED(5002, "索引构建失败"),

    INTERNAL(9000, "服务器内部错误");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int code() {
        return code;
    }

    public String message() {
        return message;
    }
}