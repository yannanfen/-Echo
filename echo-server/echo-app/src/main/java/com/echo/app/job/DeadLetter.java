package com.echo.app.job;

/** 死信：任务彻底失败（不可重试或次数耗尽）后的留档，原 job 行保留不动。 */
public record DeadLetter(
        String id,
        String jobId,
        String type,
        String payload,
        String error,
        int attempts,
        long createdAtMs) {
}