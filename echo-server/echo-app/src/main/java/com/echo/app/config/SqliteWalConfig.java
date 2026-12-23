package com.echo.app.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * SQLite 默认是 DELETE 日志模式，读和写互斥：转写任务/审计在写库的时候，
 * 前端轮询会议列表、进度这类读请求就会撞上 SQLITE_BUSY（"database is locked"）。
 *
 * WAL（Write-Ahead Logging）模式下读不挡写、写不挡读，是 SQLite 官方推荐的并发方案：
 *   - journal_mode=WAL 写进数据库文件，一次设置永久生效（启动时重复执行也安全）；
 *   - synchronous=NORMAL 是 WAL 下的推荐搭配，少 fsync、更快，掉电可能丢最后几条事务；
 *   - busy_timeout 仍是每连接参数，继续由 Hikari 的 connection-init-sql 管。
 *
 * 只对 SQLite 数据源生效；MySQL 集成测试没有这些 PRAGMA，直接跳过。
 */
@Component
public class SqliteWalConfig {

    private static final Logger log = LoggerFactory.getLogger(SqliteWalConfig.class);

    private final JdbcTemplate jdbc;
    private final String url;

    public SqliteWalConfig(JdbcTemplate jdbc, @Value("${spring.datasource.url:}") String url) {
        this.jdbc = jdbc;
        this.url = url;
    }

    @PostConstruct
    public void enableWal() {
        if (url == null || !url.startsWith("jdbc:sqlite:")) {
            return;
        }
        String mode = jdbc.queryForObject("PRAGMA journal_mode=WAL", String.class);
        jdbc.execute("PRAGMA synchronous=NORMAL");
        log.info("SQLite 已启用 WAL（journal_mode={}），读写不再互相阻塞", mode);
    }
}
