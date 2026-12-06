package com.echo.app.upload;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.BlobStore;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import com.echo.port.model.MediaAsset;
import com.echo.port.upload.CompleteResult;
import com.echo.port.upload.InitCmd;
import com.echo.port.upload.InitResult;
import com.echo.port.upload.UploadStatus;
import com.echo.testkit.FakeBlobStore;
import com.echo.testkit.FakeClock;
import com.echo.testkit.FakeIdGen;
import com.echo.testkit.FakeJobQueue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * M1 五条核心用例。全部不启动 Spring：DAO 用内存实现，端口用 testkit 的 Fake。
 */
class UploadServiceImplTest {

    private static final int CHUNK = 1024;

    @TempDir
    Path tmp;

    private FakeClock clock;
    private InMemoryMediaAssetDao assets;
    private InMemoryUploadSessionDao sessions;
    private FakeJobQueue queue;
    private FakeBlobStore blobStore;
    private CountingBlobStore counting;
    private UploadServiceImpl service;
    private Path uploadRoot;

    @BeforeEach
    void setUp() throws IOException {
        clock = new FakeClock(1_700_000_000_000L);
        assets = new InMemoryMediaAssetDao();
        sessions = new InMemoryUploadSessionDao();
        queue = new FakeJobQueue(clock, new FakeIdGen());
        blobStore = FakeBlobStore.inTempDir();
        counting = new CountingBlobStore(blobStore);
        uploadRoot = tmp.resolve("upload");
        service = new UploadServiceImpl(assets, sessions, counting, queue, clock, new FakeIdGen(),
                uploadRoot, CHUNK, 64L * 1024 * 1024);
    }

    @Test
    void initThenCompleteProducesReadyAssetAndOneJob() throws Exception {
        byte[] data = bytes(3000);
        String sha = sha(data);
        InitResult init = service.init(new InitCmd("a.m4a", data.length, sha, null));
        assertThat(init.status()).isEqualTo(UploadStatus.NEW);
        putAll(init, data);

        CompleteResult done = service.complete(init.sessionId());

        assertThat(done.sha256()).isEqualTo(sha);
        assertThat(done.size()).isEqualTo(data.length);
        assertThat(done.dedup()).isFalse();
        assertThat(assets.findById(done.assetId())).hasValueSatisfying(a -> {
            assertThat(a.status()).isEqualTo("READY");
            assertThat(a.sha256()).isEqualTo(sha);
        });
        assertThat(blobStore.exists(sha)).isTrue();
        List<Job> jobs = pendingJobs();
        assertThat(jobs).hasSize(1);
        assertThat(jobs.get(0).type()).isEqualTo(com.echo.port.model.JobType.TRANSCRIBE);
        assertThat(jobs.get(0).payload()).contains(done.assetId());
        assertThat(sessions.findById(init.sessionId())).isEmpty();
    }

    @Test
    void putChunkIsIdempotent() {
        byte[] data = bytes(3000);
        InitResult init = service.init(new InitCmd("b.m4a", data.length, null, null));
        service.putChunk(init.sessionId(), 0, new ByteArrayInputStream(data, 0, CHUNK), CHUNK);
        service.putChunk(init.sessionId(), 0, new ByteArrayInputStream(data, 0, CHUNK), CHUNK);
        service.putChunk(init.sessionId(), 1, new ByteArrayInputStream(data, CHUNK, CHUNK), CHUNK);
        service.putChunk(init.sessionId(), 1, new ByteArrayInputStream(data, CHUNK, CHUNK), CHUNK);
        service.putChunk(init.sessionId(), 2, new ByteArrayInputStream(data, 2 * CHUNK, 952), 952);

        assertThat(service.resume(init.sessionId()).received()).containsExactly(0, 1, 2);
        assertThat(service.complete(init.sessionId()).assetId()).isNotBlank();
    }

    @Test
    void secondInitAfterInterruptionReturnsResumable() {
        byte[] data = bytes(3000);
        InitResult first = service.init(new InitCmd("c.m4a", data.length, null, null));
        service.putChunk(first.sessionId(), 0, new ByteArrayInputStream(data, 0, CHUNK), CHUNK);
        service.putChunk(first.sessionId(), 2, new ByteArrayInputStream(data, 2 * CHUNK, 952), 952);

        InitResult second = service.init(new InitCmd("c.m4a", data.length, null, null));

        assertThat(second.status()).isEqualTo(UploadStatus.RESUMABLE);
        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(second.received()).containsExactly(0, 2);
        assertThat(second.missing()).containsExactly(1);
    }

    @Test
    void hashMismatchRejectsAndCleansUp() {
        byte[] data = bytes(3000);
        String wrong = "0".repeat(64);
        InitResult init = service.init(new InitCmd("d.m4a", data.length, wrong, null));
        putAll(init, data);

        assertThatThrownBy(() -> service.complete(init.sessionId()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).errorCode()).isEqualTo(ErrorCode.BAD_CHUNK));

        assertThat(sessions.findById(init.sessionId())).isEmpty();
        assertThat(assets.findBySha256(sha(data))).isEmpty();
        assertThat(counting.puts.get()).isZero();
        assertThat(uploadRoot.resolve(init.sessionId())).doesNotExist();
    }

    @Test
    void dedupInitSkipsTransferAndNeverWritesBlobAgain() {
        byte[] data = bytes(2500);
        String sha = sha(data);
        InitResult init = service.init(new InitCmd("e.m4a", data.length, sha, null));
        putAll(init, data);
        String assetId = service.complete(init.sessionId()).assetId();
        int putsAfterFirst = counting.puts.get();

        InitResult again = service.init(new InitCmd("e-copy.m4a", data.length, sha, null));

        assertThat(again.status()).isEqualTo(UploadStatus.DEDUP);
        assertThat(again.assetId()).isEqualTo(assetId);
        assertThat(again.sessionId()).isNull();
        assertThat(counting.puts.get()).isEqualTo(putsAfterFirst);
    }

    @Test
    void concurrentCompleteOnSameSessionYieldsSingleAssetAndJob() throws Exception {
        byte[] data = bytes(4000);
        InitResult init = service.init(new InitCmd("f.m4a", data.length, null, null));
        putAll(init, data);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        for (int i = 0; i < 2; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    service.complete(init.sessionId());
                    ok.incrementAndGet();
                } catch (Exception e) {
                    failed.incrementAndGet();
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        // 一个成功合并，另一个会话已不存在 → 整体只产出一个资产、一条任务
        assertThat(ok.get() + failed.get()).isEqualTo(2);
        assertThat(assets.findBySha256(sha(data))).isPresent();
        assertThat(pendingJobs()).hasSize(1);
    }

    @Test
    void concurrentChunkUploadsKeepEveryBit() throws Exception {
        // 回归：位图读-改-写曾因并发丢位，导致 complete 报"分片未收齐"
        byte[] data = bytes(4 * CHUNK);
        InitResult init = service.init(new InitCmd("h.m4a", data.length, null, null));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            pool.submit(() -> {
                try {
                    start.await();
                    service.putChunk(init.sessionId(), idx,
                            new ByteArrayInputStream(data, idx * CHUNK, CHUNK), CHUNK);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(service.resume(init.sessionId()).received()).containsExactly(0, 1, 2, 3);
        assertThat(service.complete(init.sessionId()).size()).isEqualTo(data.length);
    }

    @Test
    void cleanerRemovesSessionsOlderThanTtl() {
        byte[] data = bytes(1200);
        InitResult init = service.init(new InitCmd("g.m4a", data.length, null, null));
        assertThat(service.resume(init.sessionId())).isNotNull();

        clock.advance(25L * 3600 * 1000);

        assertThat(service.cleanupExpired(24L * 3600 * 1000)).isEqualTo(1);
        assertThat(sessions.findById(init.sessionId())).isEmpty();
        assertThat(uploadRoot.resolve(init.sessionId())).doesNotExist();
    }

    // ---------- helpers ----------

    private void putAll(InitResult init, byte[] data) {
        for (int i = 0; i < init.totalChunks(); i++) {
            int offset = i * init.chunkSize();
            int len = Math.min(init.chunkSize(), data.length - offset);
            service.putChunk(init.sessionId(), i, new ByteArrayInputStream(data, offset, len), len);
        }
    }

    private List<Job> pendingJobs() {
        List<Job> out = new java.util.ArrayList<>();
        Optional<Job> next;
        while ((next = queue.claim("tester")).isPresent()) {
            out.add(next.get());
        }
        return out;
    }

    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            b[i] = (byte) (i * 31 + 7);
        }
        return b;
    }

    private static String sha(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------- 计数型 Fake 与内存 DAO ----------

    static final class CountingBlobStore implements BlobStore {
        final AtomicInteger puts = new AtomicInteger();
        private final BlobStore delegate;

        CountingBlobStore(BlobStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean exists(String sha256) {
            return delegate.exists(sha256);
        }

        @Override
        public long size(String sha256) {
            return delegate.size(sha256);
        }

        @Override
        public void put(String sha256, java.io.InputStream in, long expectedSize) throws IOException {
            puts.incrementAndGet();
            delegate.put(sha256, in, expectedSize);
        }

        @Override
        public java.io.InputStream open(String sha256) throws IOException {
            return delegate.open(sha256);
        }

        @Override
        public Path path(String sha256) throws IOException {
            return delegate.path(sha256);
        }

        @Override
        public void delete(String sha256) {
            delegate.delete(sha256);
        }
    }

    static final class InMemoryMediaAssetDao implements MediaAssetDao {
        private final Map<String, MediaAsset> byId = new HashMap<>();
        private final Map<String, MediaAsset> bySha = new HashMap<>();

        @Override
        public Optional<MediaAsset> findBySha256(String sha256) {
            return Optional.ofNullable(bySha.get(sha256));
        }

        @Override
        public Optional<MediaAsset> findById(String id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public void insert(MediaAsset asset) {
            if (bySha.containsKey(asset.sha256())) {
                throw new IllegalStateException("UNIQUE constraint failed: media_asset.sha256");
            }
            byId.put(asset.id(), asset);
            bySha.put(asset.sha256(), asset);
        }

        @Override
        public void updateStatus(String id, String status) {
            MediaAsset a = byId.get(id);
            if (a != null) {
                MediaAsset updated = new MediaAsset(a.id(), a.sha256(), a.originalName(), a.sizeBytes(),
                        a.durationMs(), status, a.createdAtMs());
                byId.put(id, updated);
                bySha.put(a.sha256(), updated);
            }
        }
    }

    static final class InMemoryUploadSessionDao implements UploadSessionDao {
        private final Map<String, UploadSession> byId = new HashMap<>();

        @Override
        public Optional<UploadSession> findById(String id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<UploadSession> findOpenByFingerprint(String filename, long size) {
            return byId.values().stream()
                    .filter(s -> s.filename().equals(filename) && s.size() == size)
                    .findFirst();
        }

        @Override
        public void insert(UploadSession session) {
            byId.put(session.id(), session);
        }

        @Override
        public void saveMask(String id, byte[] mask, long updatedAtMs) {
            UploadSession s = byId.get(id);
            if (s != null) {
                byId.put(id, new UploadSession(s.id(), s.filename(), s.size(), s.sha256(), s.chunkSize(),
                        s.totalChunks(), mask, s.createdAtMs(), updatedAtMs));
            }
        }

        @Override
        public List<UploadSession> listCreatedBefore(long cutoffMs) {
            return byId.values().stream().filter(s -> s.createdAtMs() < cutoffMs).toList();
        }

        @Override
        public void delete(String id) {
            byId.remove(id);
        }
    }
}