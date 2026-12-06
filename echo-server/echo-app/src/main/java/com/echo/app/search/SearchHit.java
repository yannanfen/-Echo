package com.echo.app.search;

/** 检索结果（前端直接渲染；startMs/endMs 是绝对时间戳，点开就能跳段落）。 */
public record SearchHit(
        String chunkId,
        String meetingId,
        String meetingTitle,
        long startMs,
        long endMs,
        String snippet,
        String text,
        double score) {
}
