package com.echo.port.upload;

import java.util.List;

/** 刷新页面后查会话进度。 */
public record ResumeInfo(
        String sessionId,
        String filename,
        long size,
        int totalChunks,
        int chunkSize,
        List<Integer> received,
        List<Integer> missing) {

    public ResumeInfo {
        received = received == null ? List.of() : List.copyOf(received);
        missing = missing == null ? List.of() : List.copyOf(missing);
    }
}