package com.echo.port.model;

/**
 * 入队参数。payload 是 JSON 字符串（不含大字段，只放 id）。
 * idempotencyKey 相同则不会重复入队——这是"同一场会只转写一次"的保证。
 */
public record JobSpec(
        JobType type,
        String payload,
        String idempotencyKey,
        int maxAttempts,
        long delayMs) {

    public static JobSpec of(JobType type, String payload) {
        return new JobSpec(type, payload, null, 6, 0);
    }

    public static JobSpec idempotent(JobType type, String payload, String key) {
        return new JobSpec(type, payload, key, 6, 0);
    }

    public JobSpec withDelay(long delayMs) {
        return new JobSpec(type, payload, idempotencyKey, maxAttempts, delayMs);
    }
}