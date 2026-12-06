package com.echo.app.search;

import com.echo.app.meeting.JdbcMeetingDao;
import com.echo.app.meeting.MeetingDao;
import com.echo.port.model.Meeting;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** M6 测试夹具：真 SQLite + 真 DAO + 哈希向量（无外部模型）。 */
final class SearchEnv {

    final JdbcTemplate jdbc;
    final JdbcSearchDao dao;
    final MeetingDao meetingDao;
    final EmbeddingStore embeddings;
    final HybridSearcher searcher;

    private SearchEnv(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.dao = new JdbcSearchDao(jdbc);
        this.meetingDao = new JdbcMeetingDao(jdbc);
        this.embeddings = new EmbeddingStore(null, dao);
        this.searcher = new HybridSearcher(dao, embeddings, new Reranker(),
                new HitAssembler(meetingDao), () -> 1_766_000_000_000L);
    }

    static SearchEnv create(Path dbFile) throws Exception {
        SQLiteConfig config = new SQLiteConfig();
        config.setBusyTimeout(5000);
        SQLiteDataSource dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        try (var conn = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/sqlite/schema.sql"));
        }
        return new SearchEnv(jdbc);
    }

    SearchEnv meeting(String id, String title, long startedAtMs) {
        meetingDao.insert(new Meeting(id, "asset-" + id, title, "DONE", startedAtMs, startedAtMs));
        return this;
    }

    /** 手工塞一个切片（绕过 M4，专注 M6 行为）。 */
    SearchEnv doc(String meetingId, int idx, String text, long startMs, long endMs) {
        String chunkId = meetingId + ":" + idx;
        dao.upsertDoc(new SearchDao.Doc(chunkId, meetingId, idx, idx, text, startMs, endMs));
        Map<String, Integer> tf = new LinkedHashMap<>();
        for (String token : Tokenizer.tokenize(text)) {
            tf.merge(token, 1, Integer::sum);
        }
        dao.insertPostings(chunkId, tf);
        embeddings.embedForChunk(chunkId, text);
        return this;
    }
}
