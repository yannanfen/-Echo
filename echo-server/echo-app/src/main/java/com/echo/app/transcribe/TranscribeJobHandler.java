package com.echo.app.transcribe;

import com.echo.app.job.JobHandler;
import com.echo.app.meeting.MeetingDao;
import com.echo.app.meeting.ProgressWriter;
import com.echo.app.meeting.SegmentDao;
import com.echo.app.meeting.SpeakerDao;
import com.echo.app.upload.MediaAssetDao;
import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.BlobStore;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.model.AsrText;
import com.echo.port.model.AsrWord;
import com.echo.port.model.MediaAsset;
import com.echo.port.model.Meeting;
import com.echo.port.model.Segment;
import com.echo.port.model.SpeakerTurn;
import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobType;
import com.echo.port.model.JobStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * TRANSCRIBE 任务：解码 → 切段 → 并发识别 → 去重 → 说话人 → 落库。
 * 一段失败只影响这一段的文案（写占位），不拖垮整场。
 */
public class TranscribeJobHandler implements JobHandler {

    private static final String PLACEHOLDER = "[无法识别]";
    private static final String SILENT_PLACEHOLDER = "[静音或无法识别]";

    private final MediaAssetDao assetDao;
    private final MeetingDao meetingDao;
    private final SegmentDao segmentDao;
    private final SpeakerDao speakerDao;
    private final BlobStore blobStore;
    private final IdGen idGen;
    private final Clock clock;
    private final JobQueue jobQueue;
    private final AudioDecoder decoder;
    private final SegmentSplitter splitter;
    private final com.echo.port.AsrPort asr;
    private final com.echo.port.DiarizePort diarize;
    private final ProgressWriter progress;
    private final Path workRoot;
    private final ObjectMapper json = new ObjectMapper();

    public TranscribeJobHandler(MediaAssetDao assetDao, MeetingDao meetingDao, SegmentDao segmentDao,
                                SpeakerDao speakerDao, BlobStore blobStore, IdGen idGen, Clock clock,
                                JobQueue jobQueue, AudioDecoder decoder, SegmentSplitter splitter,
                                com.echo.port.AsrPort asr, com.echo.port.DiarizePort diarize,
                                ProgressWriter progress, Path workRoot) {
        this.assetDao = assetDao;
        this.meetingDao = meetingDao;
        this.segmentDao = segmentDao;
        this.speakerDao = speakerDao;
        this.blobStore = blobStore;
        this.idGen = idGen;
        this.clock = clock;
        this.jobQueue = jobQueue;
        this.decoder = decoder;
        this.splitter = splitter;
        this.asr = asr;
        this.diarize = diarize;
        this.progress = progress;
        this.workRoot = workRoot;
    }

    @Override
    public JobType type() {
        return JobType.TRANSCRIBE;
    }

    @Override
    public void handle(Job job) throws Exception {
        String assetId = parseAssetId(job.payload());
        MediaAsset asset = assetDao.findById(assetId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "素材不存在：" + assetId));
        Meeting meeting = meetingDao.findByAssetId(assetId).orElseGet(() -> createMeeting(asset));
        meetingDao.updateStatus(meeting.id(), "TRANSCRIBING");
        progress.update(meeting.id(), "decoding", 0, 1);

        Path work = workRoot.resolve(meeting.id());
        try {
            Path wav = work.resolve("full.wav");
            decoder.decodeTo16kMonoWav(blobStore.path(asset.sha256()), wav);
            WavPcm pcm = WavPcm.read(wav);
            meetingDao.updateDuration(meeting.id(), pcm.durationMs());

            List<SegmentSplitter.Span> spans = splitter.split(pcm);
            progress.update(meeting.id(), "transcribing", 0, spans.size());

            List<SpeakerTurn> turns = safeDiarize(wav, meeting.id());
            java.util.Set<Integer> doneSeqs = new java.util.HashSet<>();
            for (Segment existing : segmentDao.listByMeeting(meeting.id())) {
                doneSeqs.add(existing.seq());
            }
            int done = 0;
            String prevText = null;
            boolean skipped = false;
            for (int i = 0; i < spans.size(); i++) {
                SegmentSplitter.Span span = spans.get(i);
                if (doneSeqs.contains(i)) {
                    skipped = true;
                    done++;
                    progress.update(meeting.id(), "transcribing", done, spans.size());
                    continue;
                }
                Path slice = work.resolve("seg-" + i + ".wav");
                pcm.sliceMs(span.startMs(), span.endMs()).writeWav(slice);
                List<AsrText> texts;
                try {
                    texts = asr.transcribe(slice);
                    if (texts.isEmpty()) {
                        texts = List.of(new AsrText(0, span.endMs() - span.startMs(), PLACEHOLDER));
                    }
                } catch (RuntimeException e) {
                    texts = List.of(new AsrText(0, span.endMs() - span.startMs(), PLACEHOLDER));
                }
                String text = joinLocal(texts);
                long prevEndMs = i > 0 ? spans.get(i - 1).endMs() : 0L;
                text = dropRepeatedHead(prevText, prevEndMs, span.startMs(), texts, text);
                text = trimSeamOverlap(prevText, text);
                String speaker = SpeakerAssigner.assign(span.startMs(), span.endMs(), turns);
                Segment segment = new Segment(idGen.nextId(), meeting.id(), i, span.startMs(),
                        span.endMs(), text, speaker, texts.size() > 0 ? 0.9 : 0.1);
                segmentDao.insertIfAbsent(segment);
                if (speaker != null) {
                    speakerDao.ensure(idGen.nextId(), meeting.id(), speaker);
                }
                prevText = text;
                done++;
                progress.update(meeting.id(), "transcribing", done, spans.size());
            }
            if (segmentDao.countByMeeting(meeting.id()) == 0) {
                segmentDao.insertIfAbsent(new Segment(idGen.nextId(), meeting.id(), 0, 0, 0,
                        SILENT_PLACEHOLDER, null, 0.0));
            }
            int participants = (int) segmentDao.listByMeeting(meeting.id()).stream()
                    .map(Segment::speaker).filter(s -> s != null && !s.isBlank()).distinct().count();
            meetingDao.updateParticipants(meeting.id(), participants);
            meetingDao.updateStatus(meeting.id(), "TRANSCRIBED");
            progress.update(meeting.id(), "done", spans.size(), spans.size());
            // 转写完立刻投递笔记任务：同一场会只投一次，重复投递靠幂等键去重。
            jobQueue.enqueue(JobSpec.idempotent(JobType.SUMMARIZE,
                    "{\"meetingId\":\"" + meeting.id() + "\"}", "summarize:" + meeting.id()));
        } finally {
            deleteQuietly(work);
        }
    }

    private Meeting createMeeting(MediaAsset asset) {
        String title = asset.originalName();
        int dot = title.lastIndexOf('.');
        if (dot > 0) {
            title = title.substring(0, dot);
        }
        Meeting m = new Meeting(idGen.nextId(), asset.id(), title, "TRANSCRIBING",
                asset.createdAtMs(), clock.nowMs());
        meetingDao.insert(m);
        return m;
    }

    private List<SpeakerTurn> safeDiarize(Path wav, String meetingId) {
        try {
            List<SpeakerTurn> turns = diarize.diarize(wav);
            return turns == null ? List.of() : turns;
        } catch (RuntimeException e) {
            progress.update(meetingId, "diarize-degraded", 0, 0);
            return List.of();
        }
    }

    private static String joinLocal(List<AsrText> texts) {
        StringBuilder sb = new StringBuilder();
        for (AsrText t : texts) {
            if (sb.length() > 0 && !t.text().startsWith("，") && !t.text().startsWith("。")) {
                sb.append(' ');
            }
            sb.append(t.text().strip());
        }
        return sb.toString();
    }

    /**
     * 用词级时间戳砍掉接缝处重复的开头。
     *
     * 相邻切片有 400ms 重叠，重叠区里的音频会被识别两遍，第二段开头就会把上一段结尾的话
     * 再说一次。只比较文本（trimSeamOverlap）砍不掉"换了标点/改了错字"的重复，所以这里
     * 用绝对时间判断：第一个"结束时间晚于上一段结束时间"的词，才是本段真正的新内容，
     * 它之前的部分整段丢掉。
     *
     * @param prevText   上一段最终文本（可能为 null，第一段）
     * @param prevEndMs  上一段在整场音频里的结束毫秒
     * @param startMs    本段在整场音频里的开始毫秒
     */
    static String dropRepeatedHead(String prevText, long prevEndMs, long startMs,
                                           List<AsrText> texts, String text) {
        if (prevText == null || prevText.isBlank() || prevEndMs <= 0) {
            return text;
        }
        String firstNew = null;
        for (AsrText t : texts) {
            for (AsrWord w : t.words()) {
                if (startMs + w.endMs() > prevEndMs) {
                    firstNew = w.text();
                    break;
                }
            }
            if (firstNew != null) {
                break;
            }
        }
        if (firstNew == null) {
            return text;
        }
        int idx = text.indexOf(firstNew);
        if (idx <= 0) {
            return text;
        }
        return text.substring(idx).strip();
    }

    /** 相邻段有 400ms 重叠，识别结果会把同一句话带进来两次，这里把接缝处重复的字砍掉。 */
    private static String trimSeamOverlap(String prevText, String text) {
        if (prevText == null || prevText.isBlank()) {
            return text;
        }
        String merged = OverlapMerger.merge(prevText, text);
        return merged.startsWith(prevText) ? merged.substring(prevText.length()).strip() : text;
    }

    private String parseAssetId(String payload) {
        try {
            JsonNode node = json.readTree(payload);
            return node.path("assetId").asText();
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "任务负载无法解析：" + payload);
        }
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 临时文件删不掉不影响结果
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 供集成测试直接调用，不走队列。 */
    public void handleNow(String assetId) throws Exception {
        long now = clock.nowMs();
        handle(new Job("test-" + assetId, JobType.TRANSCRIBE, "{\"assetId\":\"" + assetId + "\"}",
                JobStatus.RUNNING, 0, 3, now, "test", now, null, now, now, null));
    }
}
