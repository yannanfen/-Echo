package com.echo.app.upload;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.BlobStore;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobType;
import com.echo.port.model.MediaAsset;
import com.echo.port.upload.CompleteResult;
import com.echo.port.upload.InitCmd;
import com.echo.port.upload.InitResult;
import com.echo.port.upload.ResumeInfo;
import com.echo.port.upload.UploadApi;
import com.echo.port.upload.UploadStatus;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 上传核心。三条硬要求：
 * 1) 合并 2GB 文件时内存恒定——全程 8KB 缓冲流式拷贝，绝不整文件进内存；
 * 2) 分片先写 .tmp 再原子改名，进程被杀只会留下"未完成"的分片，不会留下半截有效分片；
 * 3) 合并时边拼边算 SHA-256，与客户端给的哈希比对，不符就清理临时文件并报错。
 */
public class UploadServiceImpl implements UploadApi {

    private static final int BUFFER_SIZE = 8192;

    private final MediaAssetDao assets;
    private final UploadSessionDao sessions;
    private final BlobStore blobStore;
    private final JobQueue jobQueue;
    private final Clock clock;
    private final IdGen idGen;
    private final Path uploadRoot;
    private final int defaultChunkSize;
    private final long maxSize;
    /** 每个会话一把锁：位图读改写串行，complete 也复用同一把锁。 */
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public UploadServiceImpl(MediaAssetDao assets, UploadSessionDao sessions, BlobStore blobStore,
                             JobQueue jobQueue, Clock clock, IdGen idGen,
                             Path uploadRoot, int defaultChunkSize, long maxSize) {
        if (defaultChunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize 必须大于 0: " + defaultChunkSize);
        }
        this.assets = assets;
        this.sessions = sessions;
        this.blobStore = blobStore;
        this.jobQueue = jobQueue;
        this.clock = clock;
        this.idGen = idGen;
        this.uploadRoot = uploadRoot;
        this.defaultChunkSize = defaultChunkSize;
        this.maxSize = maxSize;
    }

    @Override
    public InitResult init(InitCmd cmd) {
        if (cmd.filename() == null || cmd.filename().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "filename 不能为空");
        }
        if (cmd.size() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "size 必须大于 0");
        }
        if (cmd.size() > maxSize) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE,
                    "文件 " + cmd.size() + " 字节，超过上限 " + maxSize);
        }
        String sha = normalizeSha(cmd.sha256());

        if (sha != null) {
            Optional<MediaAsset> existing = assets.findBySha256(sha);
            if (existing.isPresent()) {
                MediaAsset asset = existing.get();
                return new InitResult(null, UploadStatus.DEDUP, 0, 0, List.of(), List.of(), asset.id());
            }
        }

        Optional<UploadSession> open = sessions.findOpenByFingerprint(cmd.filename(), cmd.size());
        if (open.isPresent()) {
            UploadSession s = open.get();
            boolean sameContent = sha == null || s.sha256() == null || sha.equalsIgnoreCase(s.sha256());
            if (sameContent) {
                return new InitResult(s.id(), UploadStatus.RESUMABLE, s.totalChunks(), s.chunkSize(),
                        s.receivedIndices(), s.missingIndices(), null);
            }
            discard(s.id());
        }

        int chunkSize = cmd.chunkSize() == null ? defaultChunkSize : Math.toIntExact(cmd.chunkSize());
        if (chunkSize <= 0 || chunkSize > cmd.size()) {
            chunkSize = (int) Math.min(defaultChunkSize, cmd.size());
        }
        int totalChunks = (int) ((cmd.size() + chunkSize - 1) / chunkSize);
        String id = idGen.nextId();
        long now = clock.nowMs();
        byte[] mask = ChunkMask.create(totalChunks);
        sessions.insert(new UploadSession(id, cmd.filename(), cmd.size(), sha, chunkSize, totalChunks,
                mask, now, now));
        createChunkDir(id);
        return new InitResult(id, UploadStatus.NEW, totalChunks, chunkSize, List.of(),
                missingOf(totalChunks), null);
    }

    @Override
    public void putChunk(String sessionId, int index, InputStream data, long length) {
        UploadSession s = require(sessionId);
        if (index < 0 || index >= s.totalChunks()) {
            throw new BusinessException(ErrorCode.BAD_CHUNK,
                    "分片下标越界: " + index + "/" + s.totalChunks());
        }
        long expected = expectedChunkLength(s, index);
        if (length >= 0 && length != expected) {
            throw new BusinessException(ErrorCode.BAD_CHUNK,
                    "分片 " + index + " 长度不符: 期望 " + expected + " 实际 " + length);
        }
        Path dir = createChunkDir(sessionId);
        Path tmp = dir.resolve(index + ".part.tmp");
        Path part = dir.resolve(index + ".part");
        long written = 0L;
        try (InputStream in = data; OutputStream out = Files.newOutputStream(tmp)) {
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                written += n;
            }
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new BusinessException(ErrorCode.BLOB_WRITE_FAILED, "分片写入失败: " + e.getMessage());
        }
        if (written != expected) {
            deleteQuietly(tmp);
            throw new BusinessException(ErrorCode.BAD_CHUNK,
                    "分片 " + index + " 字节数不符: 期望 " + expected + " 实际 " + written);
        }
        try {
            Files.move(tmp, part, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new BusinessException(ErrorCode.BLOB_WRITE_FAILED, "分片改名失败: " + e.getMessage());
        }

        // 位图是"读-改-写"，并发传两片时必须串行，否则后写的会盖掉先写的（丢位）
        Object lock = locks.computeIfAbsent(sessionId, k -> new Object());
        synchronized (lock) {
            UploadSession fresh = require(sessionId);
            byte[] mask = fresh.receivedMask().clone();
            ChunkMask.set(mask, index);
            sessions.saveMask(sessionId, mask, clock.nowMs());
        }
    }

    @Override
    public CompleteResult complete(String sessionId) {
        Object lock = locks.computeIfAbsent(sessionId, k -> new Object());
        synchronized (lock) {
            return doComplete(sessionId);
        }
    }

    private CompleteResult doComplete(String sessionId) {
        UploadSession s = require(sessionId);
        if (!s.complete()) {
            throw new BusinessException(ErrorCode.BAD_CHUNK,
                    "分片未收齐，缺: " + s.missingIndices());
        }
        Path dir = chunkDir(sessionId);
        Path merged = dir.resolve("merged.tmp");
        MessageDigest digest = sha256Digest();
        long total = 0L;
        try (OutputStream out = Files.newOutputStream(merged)) {
            byte[] buf = new byte[BUFFER_SIZE];
            for (int i = 0; i < s.totalChunks(); i++) {
                Path part = dir.resolve(i + ".part");
                try (InputStream raw = Files.newInputStream(part);
                     java.security.DigestInputStream in = new java.security.DigestInputStream(raw, digest)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        total += n;
                    }
                }
            }
        } catch (IOException e) {
            discard(sessionId);
            throw new BusinessException(ErrorCode.BLOB_WRITE_FAILED, "合并失败: " + e.getMessage());
        }

        String sha = HexFormat.of().formatHex(digest.digest());
        if (total != s.size()) {
            discard(sessionId);
            throw new BusinessException(ErrorCode.BAD_CHUNK,
                    "合并后大小不符: 期望 " + s.size() + " 实际 " + total);
        }
        if (s.sha256() != null && !s.sha256().equalsIgnoreCase(sha)) {
            discard(sessionId);
            throw new BusinessException(ErrorCode.BAD_CHUNK,
                    "整文件哈希不符: 客户端 " + s.sha256() + " 实际 " + sha);
        }

        Optional<MediaAsset> existing = assets.findBySha256(sha);
        String assetId;
        boolean dedup = existing.isPresent();
        if (dedup) {
            assetId = existing.get().id();
        } else {
            assetId = idGen.nextId();
            try (InputStream in = Files.newInputStream(merged)) {
                blobStore.put(sha, in, total);
            } catch (IOException e) {
                discard(sessionId);
                throw new BusinessException(ErrorCode.BLOB_WRITE_FAILED, "落盘失败: " + e.getMessage());
            }
            assets.insert(new MediaAsset(assetId, sha, s.filename(), total, 0L, "READY", clock.nowMs()));
        }

        jobQueue.enqueue(JobSpec.idempotent(JobType.TRANSCRIBE,
                "{\"assetId\":\"" + assetId + "\"}", "transcribe:" + assetId));
        discard(sessionId);
        return new CompleteResult(assetId, sha, total, dedup);
    }

    @Override
    public ResumeInfo resume(String sessionId) {
        UploadSession s = require(sessionId);
        return new ResumeInfo(s.id(), s.filename(), s.size(), s.totalChunks(), s.chunkSize(),
                s.receivedIndices(), s.missingIndices());
    }

    /** 清理超过 ttl 的未完成会话，返回清理个数。由 UploadSessionCleaner 定时调用。 */
    public int cleanupExpired(long ttlMs) {
        long cutoff = clock.nowMs() - ttlMs;
        int removed = 0;
        for (UploadSession s : sessions.listCreatedBefore(cutoff)) {
            discard(s.id());
            removed++;
        }
        return removed;
    }

    private void discard(String sessionId) {
        sessions.findById(sessionId).ifPresent(s -> {
            // 整个会话目录都删（chunk/ 及其父目录），否则残留 <sessionId>/ 空壳
            deleteRecursively(uploadRoot.resolve(sessionId));
            sessions.delete(sessionId);
        });
    }

    private UploadSession require(String sessionId) {
        return sessions.findById(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "上传会话不存在: " + sessionId));
    }

    private Path chunkDir(String sessionId) {
        return uploadRoot.resolve(sessionId).resolve("chunk");
    }

    private Path createChunkDir(String sessionId) {
        Path dir = chunkDir(sessionId);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.BLOB_WRITE_FAILED, "创建临时目录失败: " + e.getMessage());
        }
        return dir;
    }

    private static long expectedChunkLength(UploadSession s, int index) {
        if (index < s.totalChunks() - 1) {
            return s.chunkSize();
        }
        return s.size() - (long) index * s.chunkSize();
    }

    private static String normalizeSha(String sha) {
        if (sha == null || sha.isBlank()) {
            return null;
        }
        if (sha.length() != 64 || !sha.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "sha256 必须是 64 位十六进制");
        }
        return sha.toLowerCase();
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 SHA-256", e);
        }
    }

    private static List<Integer> missingOf(int totalChunks) {
        List<Integer> all = new ArrayList<>(totalChunks);
        for (int i = 0; i < totalChunks; i++) {
            all.add(i);
        }
        return all;
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // 清理失败不影响主流程，下次重传会覆盖
        }
    }

    private void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (var stream = Files.walk(dir)) {
            stream.sorted(java.util.Comparator.reverseOrder()).forEach(UploadServiceImpl::deleteQuietly);
        } catch (IOException ignored) {
            // 目录清理失败留待下次
        }
    }
}