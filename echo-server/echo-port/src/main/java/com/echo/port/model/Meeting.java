package com.echo.port.model;

/**
 * 一场会议（一次录音 = 一场会）。
 * status: UPLOADED → TRANSCRIBING → TRANSCRIBED → SUMMARIZING → DONE，失败为 FAILED。
 */
public record Meeting(
        String id,
        String assetId,
        String title,
        String status,
        long startedAtMs,
        long createdAtMs) {
}