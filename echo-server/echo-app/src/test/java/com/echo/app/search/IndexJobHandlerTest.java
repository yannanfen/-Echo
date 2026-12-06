package com.echo.app.search;

import com.echo.app.note.JdbcNoteDao;
import com.echo.app.note.NoteDao;
import com.echo.port.model.Job;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IndexJobHandlerTest {

    @TempDir
    Path dir;

    private SearchEnv env;
    private NoteDao noteDao;
    private IndexJobHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        env = SearchEnv.create(dir.resolve("index.db"))
                .meeting("m1", "周会", 1_766_000_000_000L);
        noteDao = new JdbcNoteDao(env.jdbc);
        handler = new IndexJobHandler(env.meetingDao, noteDao, env.dao, env.embeddings);
        noteDao.replaceChunks("m1", List.of(
                new NoteDao.NoteChunk(0, 0, 30_000, "报销流程本周三上线，灰度百分之十", List.of("s-1")),
                new NoteDao.NoteChunk(1, 30_000, 60_000, "上线后每天看一次错误率", List.of("s-2"))));
    }

    private static Job job(String payload) {
        return new Job("j1", JobType.INDEX, payload, JobStatus.PENDING,
                0, 6, 0, null, 0, null, 0, 0, null);
    }

    @Test
    void indexesAllChunksWithAbsoluteTimestamps() throws Exception {
        handler.handle(job("{\"meetingId\":\"m1\"}"));

        assertThat(env.dao.countDocs()).isEqualTo(2);
        assertThat(env.dao.countPostings()).isGreaterThan(0);
        List<SearchDao.Doc> docs = env.dao.findByIds(List.of("m1:1"));
        assertThat(docs).hasSize(1);
        // 相对偏移 + 会议开始时间 = 绝对时间
        assertThat(docs.get(0).tsStartMs()).isEqualTo(1_766_000_000_000L + 30_000);
        assertThat(docs.get(0).tsEndMs()).isEqualTo(1_766_000_000_000L + 60_000);
    }

    @Test
    void rebuildIsIdempotent() throws Exception {
        handler.handle(job("{\"meetingId\":\"m1\"}"));
        handler.handle(job("{\"meetingId\":\"m1\"}"));

        assertThat(env.dao.countDocs()).isEqualTo(2);
        assertThat(env.searcher.search("报销流程", null, null, 10)).isNotEmpty();
    }

    @Test
    void unknownMeetingFailsLoudly() {
        assertThatThrownBy(() -> handler.handle(job("{\"meetingId\":\"nope\"}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("会议不存在");
    }

    @Test
    void missingMeetingIdInPayloadIsRejected() {
        assertThatThrownBy(() -> IndexJobHandler.payloadMeetingId("{}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
