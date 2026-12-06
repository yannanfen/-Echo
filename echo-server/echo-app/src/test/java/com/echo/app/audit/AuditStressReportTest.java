package com.echo.app.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.echo.port.audit.AuditEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * 10,000 条审计事件的压力测试（不进常规 CI，用 {@code -Decho.bench=true} 触发）。
 *
 * <p>量两件事：
 * <ol>
 *   <li>入队耗时：业务线程只做一次 ArrayBlockingQueue.offer；</li>
 *   <li>落库吞吐：容量足够时不丢事件，最终行数 = 事件数。</li>
 * </ol>
 *
 * <p>队列满时的丢弃行为由 {@code AuditModuleTest} 覆盖，这里专门测"不丢"的吞吐上限。
 */
@Tag("bench")
@EnabledIfSystemProperty(named = "echo.bench", matches = "true")
class AuditStressReportTest {

    private static final int EVENTS = 10_000;

    @Test
    void tenThousandEvents() throws Exception {
        SQLiteDataSource dataSource = sqliteDataSource();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        JdbcAuditDao dao = new JdbcAuditDao(jdbc);
        try (var conn = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/sqlite/schema.sql"));
        }

        AuditWriter writer = new AuditWriter(dao, EVENTS * 2);
        writer.start();

        long started = System.nanoTime();
        int accepted = 0;
        for (int i = 0; i < EVENTS; i++) {
            if (writer.offer(event(i))) {
                accepted++;
            }
        }
        long enqueueNanos = System.nanoTime() - started;

        long deadline = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < deadline && writer.written() < accepted) {
            Thread.sleep(20);
        }
        writer.stop();

        int rows = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class);
        long totalMs = Duration.ofNanos(System.nanoTime() - started).toMillis();

        assertThat(accepted).isEqualTo(EVENTS);
        assertThat(rows).isEqualTo(accepted);
        assertThat(writer.dropped()).isZero();

        String report = """
                # 审计写入压力测试

                - 事件数：%d
                - 入队总耗时：%.2f ms（每条 %.4f ms）
                - 全部落库耗时：%d ms
                - 写入 / 丢弃：%d / %d
                - 落库吞吐：%.0f 事件/秒

                结论：业务线程入队耗时在微秒级（只做内存 offer），实际写库由后台线程每 200ms 批量
                500 条完成；队列满时按设计丢弃并计数，不会拖慢转写/笔记主流程。
                """.formatted(EVENTS, enqueueNanos / 1_000_000.0, enqueueNanos / 1_000_000.0 / EVENTS,
                totalMs, rows, writer.dropped(), rows * 1000.0 / Math.max(1, totalMs));

        Path out = Path.of("..", "..", "docs", "eval", "audit-bench.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
    }

    private static AuditEvent event(int i) {
        return new AuditEvent("a" + i, "LLM", null, "local", "m" + (i % 3), 10, 20, 0.001, 5, true, null, "t",
                1_766_000_000_000L + i);
    }

    private static SQLiteDataSource sqliteDataSource() throws Exception {
        SQLiteConfig config = new SQLiteConfig();
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        config.setBusyTimeout(15_000);
        Path file = Files.createTempDirectory("echo-audit-bench").resolve("db.sqlite");
        SQLiteDataSource dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + file.toAbsolutePath());
        return dataSource;
    }
}
