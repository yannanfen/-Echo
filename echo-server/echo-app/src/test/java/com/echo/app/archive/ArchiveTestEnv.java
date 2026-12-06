package com.echo.app.archive;

import com.echo.port.model.MeetingMeta;
import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;
import com.echo.port.MeetingQueryPort;
import com.echo.port.Clock;
import com.echo.port.IdGen;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** M5 测试夹具：内存规则/记录 DAO + 固定查询端口，归档目录在临时目录下。 */
public final class ArchiveTestEnv {

    public final Path root;
    public final FakeRuleDao rules = new FakeRuleDao();
    public final FakeArchiveDao archives = new FakeArchiveDao();
    public final FixedQuery query;
    public final Clock clock = () -> 1_700_000_000_000L;
    public final IdGen ids = new SeqIds();

    public ArchiveTestEnv() {
        try {
            root = Files.createTempDirectory("echo-archive-test");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        query = new FixedQuery();
        query.add("m1", "周会", 1_700_000_000_000L, 1_800_000L, 3);
        query.segment("m1", "s-1", 0, 0, 30_000, "今天讨论归档规则。", "S1");
        query.segment("m1", "s-2", 1, 30_000, 60_000, "下周完成评审。", "S2");
    }

    public ArchiveService service() {
        return new ArchiveService(root, rules, archives, null, query, new NoNotes(), ids, clock);
    }

    public ArchiveService service(ArchiveRule rule) {
        rules.insert(rule);
        return service();
    }

    /** 无笔记时归档仍然可用（只写原文）。 */
    static final class NoNotes implements com.echo.app.note.NoteDao {
        @Override
        public Optional<com.echo.port.model.Note> findByMeeting(String meetingId) {
            return Optional.empty();
        }

        @Override
        public int save(String meetingId, com.echo.port.model.Note note, String model) {
            return 1;
        }

        @Override
        public void replaceChunks(String meetingId, List<com.echo.app.note.NoteDao.NoteChunk> chunks) {
        }

        @Override
        public List<com.echo.app.note.NoteDao.NoteChunk> listChunks(String meetingId) {
            return List.of();
        }

        @Override
        public int countChunks(String meetingId) {
            return 0;
        }

        @Override
        public int versionOf(String meetingId) {
            return 0;
        }
    }

    static final class SeqIds implements IdGen {
        private int next = 1;

        @Override
        public String nextId() {
            return "id-" + next++;
        }
    }

    public static final class FakeRuleDao implements ArchiveRuleDao {
        final Map<String, ArchiveRule> byId = new LinkedHashMap<>();

        @Override
        public List<ArchiveRule> listAll() {
            return new ArrayList<>(byId.values());
        }

        @Override
        public void insert(ArchiveRule rule) {
            byId.put(rule.id(), rule);
        }

        @Override
        public void deleteAll() {
            byId.clear();
        }
    }

    public static final class FakeArchiveDao implements ArchiveDao {
        final Map<String, ArchiveRow> records = new LinkedHashMap<>();
        final Map<String, RecycleRow> recycle = new LinkedHashMap<>();

        @Override
        public Optional<ArchiveRow> findRecord(String meetingId) {
            return Optional.ofNullable(records.get(meetingId));
        }

        @Override
        public void upsertRecord(String id, String meetingId, String path, String layout, long createdAtMs) {
            records.put(meetingId, new ArchiveRow(id, meetingId, path, layout, createdAtMs));
        }

        @Override
        public List<ArchiveRow> listRecords(int limit, int offset) {
            List<ArchiveRow> all = new ArrayList<>(records.values());
            return all.subList(Math.min(offset, all.size()), Math.min(offset + limit, all.size()));
        }

        @Override
        public int countRecords() {
            return records.size();
        }

        @Override
        public void deleteRecord(String meetingId) {
            records.remove(meetingId);
        }

        @Override
        public void insertRecycle(String id, String meetingId, String originPath, long deletedAtMs, long purgeAtMs) {
            recycle.put(meetingId, new RecycleRow(id, meetingId, originPath, deletedAtMs, purgeAtMs));
        }

        @Override
        public Optional<RecycleRow> findRecycle(String meetingId) {
            return Optional.ofNullable(recycle.get(meetingId));
        }

        @Override
        public List<RecycleRow> listRecycle(int limit) {
            List<RecycleRow> all = new ArrayList<>(recycle.values());
            return all.subList(0, Math.min(limit, all.size()));
        }

        @Override
        public void deleteRecycle(String meetingId) {
            recycle.remove(meetingId);
        }
    }

    public static final class FixedQuery implements MeetingQueryPort {
        final Map<String, MeetingMeta> metas = new LinkedHashMap<>();
        final Map<String, List<Segment>> segments = new LinkedHashMap<>();

        void add(String id, String title, long startedAt, long duration, int participants) {
            metas.put(id, new MeetingMeta(id, title, startedAt, duration, participants));
        }

        void segment(String meetingId, String id, int seq, long start, long end, String text, String speaker) {
            segments.computeIfAbsent(meetingId, k -> new ArrayList<>())
                    .add(new Segment(id, meetingId, seq, start, end, text, speaker, 0.9));
        }

        @Override
        public TranscriptView getTranscript(String meetingId) {
            return new TranscriptView(meetingId, segments.getOrDefault(meetingId, List.of()));
        }

        @Override
        public MeetingMeta getMeetingMeta(String meetingId) {
            MeetingMeta meta = metas.get(meetingId);
            if (meta == null) {
                throw new com.echo.common.BusinessException(com.echo.common.ErrorCode.NOT_FOUND, "no meeting " + meetingId);
            }
            return meta;
        }

        @Override
        public List<Segment> listSegmentsBetween(String meetingId, long fromMs, long toMs) {
            return segments.getOrDefault(meetingId, List.of()).stream()
                    .filter(s -> s.startMs() >= fromMs && s.endMs() <= toMs).toList();
        }
    }
}
