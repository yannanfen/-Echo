package com.echo.port.upload;

import java.util.List;

/**
 * @param sessionId  会话 ID（DEDUP 时为 null）
 * @param status     NEW / RESUMABLE / DEDUP
 * @param totalChunks 总分片数
 * @param chunkSize  每片字节数（最后一片可能更小）
 * @param received   已收到的分片下标（仅 RESUMABLE 有意义）
 * @param missing    还缺的分片下标
 * @param assetId    仅 DEDUP 时有值
 */
public record InitResult(
        String sessionId,
        UploadStatus status,
        int totalChunks,
        int chunkSize,
        List<Integer> received,
        List<Integer> missing,
        String assetId) {

    public InitResult {
        received = received == null ? List.of() : List.copyOf(received);
        missing = missing == null ? List.of() : List.copyOf(missing);
    }
}