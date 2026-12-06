package com.echo.app.note;

import com.echo.port.model.ActionItem;
import com.echo.port.model.Evidence;
import com.echo.port.model.Note;
import com.echo.port.model.NoteItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 真的建 SQLite 表跑一遍 DAO：ON CONFLICT/UPDATE 这类 SQL 只有真库能验证。 */
class JdbcNoteDaoTest {

    @TempDir
    Path dir;

    private JdbcNoteDao dao;

    @BeforeEach
    void setUp() throws Exception {
        Path db = dir.resolve("note.db");
        SQLiteConfig config = new SQLiteConfig();
        config.setBusyTimeout(5000);
        SQLiteDataSource dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + db.toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        runSchema(jdbc);
        dao = new JdbcNoteDao(jdbc);
    }

    private static void runSchema(JdbcTemplate jdbc) throws Exception {
        // 多语句脚本要用 ScriptUtils：JdbcTemplate.execute 只跑第一条
        try (var conn = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/sqlite/schema.sql"));
        }
    }

    private static Note note(String summary, String point) {
        return new Note("m1", summary,
                List.of(new NoteItem(point, new Evidence("s-1", 1000, ""))),
                List.of(new ActionItem("下周一灰度", "张三", "2026-12-14", new Evidence("s-2", 5000, ""))),
                0, false, NotePrompts.VERSION);
    }

    @Test
    void savesFirstVersionAndReadsItBack() {
        int version = dao.save("m1", note("本周三件事。", "转写模块本周上线"), "deepseek-chat");

        Note loaded = dao.findByMeeting("m1").orElseThrow();
        assertThat(version).isEqualTo(1);
        assertThat(loaded.summary()).isEqualTo("本周三件事。");
        assertThat(loaded.keyPoints()).hasSize(1);
        assertThat(loaded.keyPoints().get(0).evidence().segmentId()).isEqualTo("s-1");
        assertThat(loaded.todos()).hasSize(1);
        assertThat(loaded.todos().get(0).owner()).isEqualTo("张三");
        assertThat(loaded.promptVersion()).isEqualTo(NotePrompts.VERSION);
    }

    @Test
    void secondSaveIncrementsVersionAndReplacesTodos() {
        dao.save("m1", note("第一版", "转写模块本周上线"), "model-a");
        int version = dao.save("m1", new Note("m1", "第二版", List.of(), List.of(), 0, false, NotePrompts.VERSION),
                "model-b");

        Note loaded = dao.findByMeeting("m1").orElseThrow();
        assertThat(version).isEqualTo(2);
        assertThat(loaded.summary()).isEqualTo("第二版");
        assertThat(loaded.keyPoints()).isEmpty();
        assertThat(loaded.todos()).isEmpty();
    }

    @Test
    void replacesChunksWholesale() {
        dao.replaceChunks("m1", List.of(new NoteDao.NoteChunk(0, 0, 5000, "第一句", List.of("s-1"))));
        dao.replaceChunks("m1", List.of(
                new NoteDao.NoteChunk(0, 0, 5000, "第一句", List.of("s-1")),
                new NoteDao.NoteChunk(1, 4000, 9000, "第二句", List.of("s-2"))));

        assertThat(dao.countChunks("m1")).isEqualTo(2);
        assertThat(dao.listChunks("m1").get(1).segIds()).containsExactly("s-2");
    }

    @Test
    void missingNoteReturnsEmpty() {
        assertThat(dao.findByMeeting("nope")).isEmpty();
        assertThat(dao.versionOf("nope")).isEqualTo(1);
    }

    @Test
    void degradedFlagSurvivesRoundTrip() {
        dao.save("m1", new Note("m1", "原文摘录", List.of(), List.of(), 0, true, null), "degraded");

        assertThat(dao.findByMeeting("m1").orElseThrow().degraded()).isTrue();
    }
}
