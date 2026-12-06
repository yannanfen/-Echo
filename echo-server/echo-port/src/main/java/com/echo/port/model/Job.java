package com.echo.port.model;

/** 队列里的一条任务。lockedBy / lockedUntilMs 表示租约，过期即可被回收。 */
public record Job(
        String id,
        JobType type,
        String payload,
        JobStatus status,
        int attempts,
        int maxAttempts,
        long nextRunAtMs,
        String lockedBy,
        long lockedUntilMs,
        String idempotencyKey,
        long createdAtMs,
        long updatedAtMs,
        String lastError) {
}