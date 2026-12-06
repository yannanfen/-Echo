package com.echo.port.model;

/** 转写出来的一段话。speaker 可能为 null（未做说话人分离时）。 */
public record Segment(
        String id,
        String meetingId,
        int seq,
        long startMs,
        long endMs,
        String text,
        String speaker,
        double confidence) {
}