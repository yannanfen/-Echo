package com.echo.app.archive;

import com.echo.app.meeting.MeetingDao;
import com.echo.app.upload.MediaAssetDao;
import com.echo.port.BlobStore;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobType;
import com.echo.port.model.Meeting;
import com.echo.port.model.MediaAsset;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Consumer;

/**
 * 目录里出现的音频文件 → 入库 → 建会议 → 投转写任务。
 * 复用 M1 的 sha256 + BlobStore + media_asset 语义，跟"网页上传"得到的结果一致（同 sha 会秒传）。
 */
public class FolderImporter implements Consumer<Path> {

    private final Path inbox;
    private final BlobStore blobStore;
    private final MediaAssetDao assetDao;
    private final MeetingDao meetingDao;
    private final JobQueue queue;
    private final IdGen idGen;
    private final Clock clock;

    public FolderImporter(Path inbox, BlobStore blobStore, MediaAssetDao assetDao, MeetingDao meetingDao,
                          JobQueue queue, IdGen idGen, Clock clock) {
        this.inbox = inbox;
        this.blobStore = blobStore;
        this.assetDao = assetDao;
        this.meetingDao = meetingDao;
        this.queue = queue;
        this.idGen = idGen;
        this.clock = clock;
    }

    @Override
    public void accept(Path file) {
        try {
            String sha = sha256(file);
            long size = Files.size(file);
            String assetId = assetDao.findBySha256(sha).map(MediaAsset::id).orElse(null);
            if (assetId == null) {
                try (InputStream in = Files.newInputStream(file)) {
                    blobStore.put(sha, in, size);
                }
                assetId = idGen.nextId();
                assetDao.insert(new MediaAsset(assetId, sha, file.getFileName().toString(), size, 0L,
                        "READY", clock.nowMs()));
            }
            String meetingId = idGen.nextId();
            String title = file.getFileName().toString().replaceAll("\\.[^.]+$", "");
            meetingDao.insert(new Meeting(meetingId, assetId, title, "UPLOADED",
                    clock.nowMs(), clock.nowMs()));
            queue.enqueue(JobSpec.idempotent(JobType.TRANSCRIBE,
                    "{\"assetId\":\"" + assetId + "\"}", "transcribe:" + assetId));
        } catch (IOException e) {
            throw new IllegalStateException("导入失败：" + file, e);
        }
    }

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int read;
            while ((read = in.read(buf)) > 0) {
                digest.update(buf, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public Path inbox() {
        return inbox;
    }
}
