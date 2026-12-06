package com.echo.port.model;

/** 检索命中的一片。source: FTS / VECTOR / BOTH，用于解释"为什么它排第一"。 */
public record Hit(
        String chunkId,
        String meetingId,
        String meetingTitle,
        long startMs,
        long endMs,
        String snippet,
        double score,
        String source) {
}