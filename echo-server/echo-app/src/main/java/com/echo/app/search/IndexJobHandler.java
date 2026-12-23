package com.echo.app.search;

import com.echo.app.meeting.MeetingDao;
import com.echo.app.note.NoteDao;
import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobType;
import com.echo.port.model.Meeting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 建索引：一场会议的所有 note_chunk → search_doc + search_token + embedding。
 *
 * 幂等做法是"先按会议删干净再整场重建"：切片编号由 (会议, idx) 决定，重建后编号不变，
 * 因此重复执行结果一致；比逐条 upsert 简单，也顺手清掉被删掉的老切片。
 */
public class IndexJobHandler implements com.echo.app.job.JobHandler {

    private static final Logger log = LoggerFactory.getLogger(IndexJobHandler.class);

    private final MeetingDao meetingDao;
    private final NoteDao noteDao;
    private final SearchDao searchDao;
    private final EmbeddingStore embeddings;

    public IndexJobHandler(MeetingDao meetingDao, NoteDao noteDao, SearchDao searchDao,
                           EmbeddingStore embeddings) {
        this.meetingDao = meetingDao;
        this.noteDao = noteDao;
        this.searchDao = searchDao;
        this.embeddings = embeddings;
    }

    @Override
    public JobType type() {
        return JobType.INDEX;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handle(Job job) throws Exception {
        String meetingId = payloadMeetingId(job.payload());
        Meeting meeting = meetingDao.findById(meetingId)
                .orElseThrow(() -> new IllegalStateException("会议不存在: " + meetingId));
        List<NoteDao.NoteChunk> chunks = noteDao.listChunks(meetingId);
        if (chunks.isEmpty()) {
            log.info("会议 {} 没有切片，跳过建索引", meetingId);
            return;
        }
        searchDao.deleteByMeeting(meetingId);
        int docs = 0;
        for (NoteDao.NoteChunk chunk : chunks) {
            String chunkId = meetingId + ":" + chunk.idx();
            long tsStart = meeting.startedAtMs() + chunk.startMs();
            long tsEnd = meeting.startedAtMs() + chunk.endMs();
            // seg_start/seg_end 存"音频内相对毫秒"（前端拿它显示 0:00 / 0:45），
            // ts_start/ts_end 存绝对时间戳（时间范围过滤用）。别把 idx 当时间传进来。
            searchDao.upsertDoc(new SearchDao.Doc(chunkId, meetingId,
                    (int) chunk.startMs(), (int) chunk.endMs(), chunk.text(), tsStart, tsEnd));
            Map<String, Integer> tf = new LinkedHashMap<>();
            for (String token : Tokenizer.tokenize(chunk.text())) {
                tf.merge(token, 1, Integer::sum);
            }
            searchDao.insertPostings(chunkId, tf);
            embeddings.embedForChunk(chunkId, chunk.text());
            docs++;
        }
        log.info("会议 {} 建索引完成: {} 个切片, 共 {} 个倒排项",
                meetingId, docs, searchDao.countPostings());
    }

    static String payloadMeetingId(String payload) {
        try {
            com.fasterxml.jackson.databind.JsonNode node =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(payload);
            String id = node.path("meetingId").asText(null);
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("payload 缺少 meetingId");
            }
            return id;
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("payload 不是合法 JSON: " + payload, e);
        }
    }

    /** 建索引的入口：会议笔记生成后调用；幂等键保证同一场只排一次。 */
    public static void enqueue(JobQueue queue, String meetingId) {
        queue.enqueue(JobSpec.idempotent(JobType.INDEX,
                "{\"meetingId\":\"" + meetingId + "\"}", "index:" + meetingId));
    }

    /**
     * 手动重建索引用：幂等键带时间戳，保证"再点一次真的会再跑"。
     * 幂等键是给"笔记生成完自动投递"防重的，手动触发必须绕过它——
     * 否则第一次索引成功后，再点"重建索引"会因为键已存在而静默什么都不做。
     */
    public static void enqueueFresh(JobQueue queue, String meetingId) {
        queue.enqueue(JobSpec.idempotent(JobType.INDEX,
                "{\"meetingId\":\"" + meetingId + "\"}", "index:" + meetingId + ":" + System.currentTimeMillis()));
    }
}
