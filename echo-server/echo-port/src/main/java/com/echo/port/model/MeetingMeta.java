package com.echo.port.model;

/** 会议元信息（笔记标题、归档命名、检索结果展示都要用）。 */
public record MeetingMeta(
        String id,
        String title,
        long startedAtMs,
        long durationMs,
        int participantCount) {
}