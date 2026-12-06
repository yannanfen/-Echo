package com.echo.app.upload;

import java.util.List;

/** 上传会话：一个文件一次上传过程。receivedMask 是位图，第 i 位=第 i 片已收到。 */
public record UploadSession(
        String id,
        String filename,
        long size,
        String sha256,
        int chunkSize,
        int totalChunks,
        byte[] receivedMask,
        long createdAtMs,
        long updatedAtMs) {

    public List<Integer> receivedIndices() {
        return ChunkMask.indices(receivedMask, totalChunks);
    }

    public List<Integer> missingIndices() {
        return ChunkMask.missingIndices(receivedMask, totalChunks);
    }

    public boolean complete() {
        return ChunkMask.count(receivedMask, totalChunks) == totalChunks;
    }
}