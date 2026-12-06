package com.echo.port.audit;

/**
 * 一条审计记录。
 *
 * **这里没有原文**：prompt、转写文本、笔记正文都不进审计，只留指纹与长度
 * （见 {@code AuditSanitizer}）。审计是给"花了多少钱、谁在什么时候调了什么"用的，
 * 不是给"再存一份用户内容"用的。
 */
public record AuditEvent(
        String id,
        String action,
        String targetId,
        String provider,
        String model,
        int inTokens,
        int outTokens,
        double cost,
        long latencyMs,
        boolean ok,
        String error,
        String traceId,
        long createdAtMs) {

    /** 作业类事件：没有 token 概念，只有耗时和成败。 */
    public static AuditEvent job(String id, String action, String targetId, long latencyMs,
                                 boolean ok, String error, String traceId, long createdAtMs) {
        return new AuditEvent(id, action, targetId, null, null, 0, 0, 0, latencyMs, ok, error, traceId, createdAtMs);
    }
}
