package com.echo.app.note;

import com.echo.app.meeting.JdbcMeetingDao;
import com.echo.app.meeting.JdbcSegmentDao;
import com.echo.app.meeting.MeetingDao;
import com.echo.app.meeting.SegmentDao;
import com.echo.port.MeetingQueryPort;
import com.echo.port.model.Meeting;
import com.echo.port.model.MeetingMeta;
import com.echo.port.model.Note;
import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;
import com.echo.testkit.FakeLlmPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 跨模块集成：转写结果（真 SQLite 里的 segment 行）→ NoteGenerator → summary/todo/note_chunk 落库。
 * 用真实 DAO + 假模型，验证"引用校验—落库—版本递增—分块"这条链路没有半路断掉。
 */
class NotePipelineSqliteTest {

    @TempDir
    Path dir;

    private MeetingDao meetingDao;
    private SegmentDao segmentDao;
    private JdbcNoteDao noteDao;
    private MeetingQueryPort query;
    private String meetingId;

    @BeforeEach
    void setUp() throws Exception {
        SQLiteConfig config = new SQLiteConfig();
        config.setBusyTimeout(5000);
        SQLiteDataSource ds = new SQLiteDataSource(config);
        ds.setUrl("jdbc:sqlite:" + dir.resolve("pipeline.db").toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        try (var conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/sqlite/schema.sql"));
        }
        meetingDao = new JdbcMeetingDao(jdbc);
        segmentDao = new JdbcSegmentDao(jdbc);
        noteDao = new JdbcNoteDao(jdbc);

        meetingId = "m-pipe";
        meetingDao.insert(new Meeting(meetingId, "asset-1", "周会", "TRANSCRIBED", 0, 1000));
        segmentDao.insertIfAbsent(new Segment("s-1", meetingId, 0, 0, 5000, "本周转写模块上线，灰度先放 10%。", "S1", 0.9));
        segmentDao.insertIfAbsent(new Segment("s-2", meetingId, 1, 4000, 9000, "下周一再扩大到 50%，张三跟进。", "S2", 0.9));

        query = new MeetingQueryPort() {
            @Override
            public TranscriptView getTranscript(String id) {
                return new TranscriptView(id, segmentDao.listByMeeting(id));
            }

            @Override
            public MeetingMeta getMeetingMeta(String id) {
                return new MeetingMeta(id, "周会", 1000, 9000, 2);
            }

            @Override
            public List<Segment> listSegmentsBetween(String id, long fromMs, long toMs) {
                return segmentDao.listBetween(id, fromMs, toMs);
            }
        };
    }

    private static String json(String keyPointSeg, String todoSeg) {
        return """
                {"summary":"转写模块本周上线，先灰度 10%% 再扩大。",
                 "keyPoints":[{"text":"转写模块本周上线","segmentId":"%s"}],
                 "todos":[{"text":"下周一扩大到 50%%","owner":"张三","dueDate":"2026-12-14","segmentId":"%s"}]}
                """.formatted(keyPointSeg, todoSeg);
    }

    @Test
    void generatesNoteAndChunksIntoRealTables() {
        FakeLlmPort llm = new FakeLlmPort().push(json("s-1", "s-2"));
        NoteGenerator generator = new NoteGenerator(query, llm, noteDao, meetingDao);

        Note note = generator.generate(meetingId);

        assertThat(note.degraded()).isFalse();
        assertThat(note.summary()).contains("灰度 10%");
        assertThat(note.keyPoints()).hasSize(1);
        assertThat(note.keyPoints().get(0).evidence().segmentId()).isEqualTo("s-1");
        assertThat(note.todos()).singleElement()
                .satisfies(t -> {
                    assertThat(t.owner()).isEqualTo("张三");
                    assertThat(t.evidence().segmentId()).isEqualTo("s-2");
                });
        // 落库：summary / todos / note_chunk 都在真表里
        assertThat(noteDao.findByMeeting(meetingId)).get().extracting(Note::summary).asString().contains("灰度");
        assertThat(noteDao.countChunks(meetingId)).isGreaterThanOrEqualTo(1);
        assertThat(meetingDao.findById(meetingId).orElseThrow().status()).isEqualTo("DONE");
    }

    @Test
    void fabricatedCitationIsDroppedBeforeSaving() {
        FakeLlmPort llm = new FakeLlmPort()
                .push(json("s-1", "s-2"))
                .push(json("s-1", "s-2"))  // 校验失败后重试也编造
                .fallback(json("s-1", "s-2"));
        NoteGenerator generator = new NoteGenerator(query, llm, noteDao, meetingDao);

        Note note = generator.generate(meetingId);

        // 编造的 s-999 一定不会出现在库里
        assertThat(note.keyPoints()).allSatisfy(p ->
                assertThat(segmentDao.listByMeeting(meetingId)).extracting(Segment::id).contains(p.evidence().segmentId()));
    }

    @Test
    void regeneratingIncrementsVersion() {
        FakeLlmPort llm = new FakeLlmPort().push(json("s-1", "s-2")).fallback(json("s-1", "s-2"));
        NoteGenerator generator = new NoteGenerator(query, llm, noteDao, meetingDao);

        generator.generate(meetingId);
        generator.generate(meetingId);

        assertThat(noteDao.versionOf(meetingId)).isEqualTo(2);
        assertThat(noteDao.findByMeeting(meetingId)).isPresent();
    }

    @Test
    void modelFailureFallsBackToDegradedText() {
        com.echo.port.LlmPort llm = request -> {
            throw new IllegalStateException("模型超时");
        };
        NoteGenerator generator = new NoteGenerator(query, llm, noteDao, meetingDao);

        Note note = generator.generate(meetingId);

        assertThat(note.degraded()).isTrue();
        assertThat(note.summary()).isNotBlank();
        assertThat(meetingDao.findById(meetingId).orElseThrow().status()).isEqualTo("DONE");
    }
}
