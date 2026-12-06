package com.echo.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 建表脚本能在空库上执行两次不报错，并建出预期的表（幂等，启动时可重复跑）。 */
class SchemaMigrationTest {

    private static final List<String> EXPECTED_TABLES = List.of(
            "media_asset", "upload_session", "job", "dead_letter", "meeting",
            "transcript_segment", "speaker", "summary", "action_item", "note_chunk",
            "archive_rule", "tag", "meeting_tag", "archive_record", "recycle_bin",
            "search_doc", "search_token", "embedding", "provider_config", "audit_log", "cost_daily");

    @Test
    void appliesSchemaTwice(@TempDir Path dir) throws Exception {
        String url = "jdbc:sqlite:" + dir.resolve("test.db");
        try (Connection c = DriverManager.getConnection(url)) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("db/sqlite/schema.sql"));
            ScriptUtils.executeSqlScript(c, new ClassPathResource("db/sqlite/schema.sql"));
            List<String> tables = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")) {
                while (rs.next()) {
                    tables.add(rs.getString(1));
                }
            }
            for (String expected : EXPECTED_TABLES) {
                assertTrue(tables.contains(expected), "缺少表: " + expected + "，实际: " + tables);
            }
            assertEquals(EXPECTED_TABLES.size(), tables.size(), "表数量不符: " + tables);
        }
    }
}