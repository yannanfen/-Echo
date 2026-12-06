package com.echo.app.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class SqlitePathConfigTest {

    @TempDir
    Path tempDir;

    @Test
    void createsMissingDataDirectory() {
        Path db = tempDir.resolve("nested").resolve("data").resolve("echo.db");
        assertThat(Files.exists(db.getParent())).isFalse();

        new SqlitePathConfig("jdbc:sqlite:" + db.toString().replace('\\', '/')).createDirectory();

        assertThat(Files.isDirectory(db.getParent())).isTrue();
    }

    @Test
    void ignoresNonSqliteAndMemoryUrls() {
        assertThat(SqlitePathConfig.parseDirectory("jdbc:mysql://127.0.0.1:3307/echo")).isNull();
        assertThat(SqlitePathConfig.parseDirectory("jdbc:sqlite::memory:")).isNull();
        assertThat(SqlitePathConfig.parseDirectory("jdbc:sqlite:file:shared?mode=memory")).isNull();
        assertThat(SqlitePathConfig.parseDirectory("")).isNull();
    }
}