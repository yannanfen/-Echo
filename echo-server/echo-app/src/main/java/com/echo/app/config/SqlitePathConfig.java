package com.echo.app.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * SQLite 用相对路径（data/echo.db）时，父目录不存在会直接报
 * "path to 'data/echo.db': '...\data' does not exist"。
 * 启动时先把目录建出来，保证干净机器上 java -jar 一次就能跑。
 */
@Component
public class SqlitePathConfig {

    private final Path databaseDir;

    public SqlitePathConfig(@Value("${spring.datasource.url:}") String url) {
        this.databaseDir = parseDirectory(url);
    }

    @PostConstruct
    public void createDirectory() {
        if (databaseDir == null) {
            return;
        }
        try {
            Files.createDirectories(databaseDir);
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建 SQLite 数据目录：" + databaseDir, e);
        }
    }

    /**
     * 供工厂方法在拿第一个连接之前调用：@PostConstruct 的时机晚于 jobDao 工厂，
     * 所以建目录这一步必须在建 DAO 的地方同步做一次。
     */
    public static void ensureFromUrl(String url) {
        new SqlitePathConfig(url).createDirectory();
    }

    /** 从 jdbc:sqlite:xxx 里取出父目录；非 SQLite 或内存库返回 null。 */
    static Path parseDirectory(String url) {
        if (url == null || !url.startsWith("jdbc:sqlite:")) {
            return null;
        }
        String rest = url.substring("jdbc:sqlite:".length());
        if (rest.isBlank() || rest.startsWith(":memory:") || rest.startsWith("file:")) {
            return null;
        }
        Path file = Paths.get(rest);
        return file.toAbsolutePath().getParent();
    }

    Path databaseDir() {
        return databaseDir;
    }
}