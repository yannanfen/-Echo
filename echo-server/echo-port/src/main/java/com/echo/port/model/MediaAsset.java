package com.echo.port.model;

/**
 * 一份被上传的媒体文件。status: UPLOADING / READY / UNREADABLE。
 * 时间一律毫秒 long，避免 Date/LocalDateTime 混用。
 */
public record MediaAsset(
        String id,
        String sha256,
        String originalName,
        long sizeBytes,
        long durationMs,
        String status,
        long createdAtMs) {
}