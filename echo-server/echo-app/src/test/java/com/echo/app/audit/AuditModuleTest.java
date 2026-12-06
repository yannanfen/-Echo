package com.echo.app.audit;

import com.echo.port.audit.AuditEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** M8：写入器不阻塞、满了丢弃、脱敏、成本、保留期、按模型汇总。 */
class AuditModuleTest {

    @TempDir
    Path dir;

    private JdbcTemplate jdbc;
    private JdbcAuditDao dao;

    @BeforeEach
    void setUp() throws Exception {
        SQLiteConfig config = new SQLiteConfig();
        SQLiteDataSource ds = new SQLiteDataSource(config);
        ds.setUrl("jdbc:sqlite:" + dir.resolve("audit.db").toAbsolutePath());
        Connection connection = DataSourceUtils.getConnection(ds);
        try {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/sqlite/schema.sql"));
        } finally {
            DataSourceUtils.releaseConnection(connection, ds);
        }
        jdbc = new JdbcTemplate(ds);
        dao = new JdbcAuditDao(jdbc);
    }

    private static AuditEvent event(String id, String action, String model, double cost) {
        return new AuditEvent(id, action, "m-1", "deepseek", model, 100, 20, cost, 30, true, null, "trace",
                1_766_000_000_000L);
    }

    @Test
    void writerFlushesBatchIntoTable() {
        AuditWriter writer = new AuditWriter(dao);
        for (int i = 0; i < 5; i++) {
            writer.offer(event("a" + i, "LLM", "deepseek-chat", 0.001));
        }
        writer.flushNow();
        assertThat(dao.countAll()).isEqualTo(5);
        assertThat(writer.written()).isEqualTo(5);
        assertThat(writer.dropped()).isZero();
    }

    @Test
    void writerDropsInsteadOfBlockingWhenFull() {
        AuditWriter writer = new AuditWriter(dao, 2);
        assertThat(writer.offer(event("a1", "LLM", "m", 0))).isTrue();
        assertThat(writer.offer(event("a2", "LLM", "m", 0))).isTrue();
        long start = System.nanoTime();
        assertThat(writer.offer(event("a3", "LLM", "m", 0))).isFalse();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertThat(writer.dropped()).isEqualTo(1);
        assertThat(elapsedMs).isLessThan(50);
    }

    @Test
    void sanitizerKeepsFingerprintNotContent() {
        AuditSanitizer sanitizer = new AuditSanitizer();
        String text = "这次会议讨论了报销流程和上线时间";
        String fingerprint = sanitizer.fingerprint(text);

        assertThat(fingerprint).hasSize(16);
        assertThat(fingerprint).isEqualTo(sanitizer.fingerprint(text));
        assertThat(fingerprint).isNotEqualTo(sanitizer.fingerprint(text + "。"));
        assertThat(sanitizer.digest(List.of(text))).containsExactly(fingerprint + ":" + text.length());
        assertThat(sanitizer.maskKey("sk-1234567890abcdef")).isEqualTo("sk-1****");
    }

    @Test
    void sanitizerScrubsKeysFromErrors() {
        AuditSanitizer sanitizer = new AuditSanitizer();
        String error = "401 Unauthorized: Authorization: Bearer sk-abcdef1234567890 rejected";
        String masked = sanitizer.maskError(error, null);

        assertThat(masked).doesNotContain("sk-abcdef1234567890");
        assertThat(masked).contains("Bearer ****");
    }

    @Test
    void costCalculatorMatchesHandMath() {
        CostCalculator calculator = new CostCalculator();
        // 1000 in × 0.002 + 1000 out × 0.008 = 0.01
        assertThat(calculator.cost(1000, 1000, 0.002, 0.008)).isCloseTo(0.01, org.assertj.core.data.Offset.offset(1e-9));
        // 60 分钟会议：7200 in token × 0.002/1k + 800 out × 0.008/1k = 0.0144 + 0.0064
        double estimate = calculator.estimateMeeting(60, 0.002, 0.008);
        assertThat(estimate).isCloseTo(0.0208, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void retentionDeletesOnlyOldRows() {
        long now = 1_766_000_000_000L;
        long day = 24L * 3600 * 1000;
        AuditEvent old = new AuditEvent("old", "LLM", null, "p", "m", 1, 1, 0, 1, true, null, null, now - 91 * day);
        AuditEvent fresh = new AuditEvent("new", "LLM", null, "p", "m", 1, 1, 0, 1, true, null, null, now - 89 * day);
        dao.insertBatch(List.of(old, fresh));

        AuditCleaner cleaner = new AuditCleaner(dao, () -> now);
        int removed = cleaner.cleanupNow();

        assertThat(removed).isEqualTo(1);
        assertThat(dao.countAll()).isEqualTo(1);
    }

    @Test
    void costSummaryGroupsByModel() {
        long ts = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() + 1000;
        List<AuditEvent> events = new ArrayList<>();
        events.add(new AuditEvent("1", "LLM", null, "deepseek", "deepseek-chat", 10, 10, 0.5, 5, true, null, null, ts));
        events.add(new AuditEvent("2", "LLM", null, "deepseek", "deepseek-chat", 10, 10, 0.25, 5, false, "err", null, ts));
        events.add(new AuditEvent("3", "LLM", null, "ollama", "qwen2.5:7b", 10, 10, 0.0, 5, true, null, null, ts));
        events.add(new AuditEvent("4", "JOB.TRANSCRIBE", null, null, null, 0, 0, 0, 900, true, null, null, ts));
        dao.insertBatch(events);

        CostService service = new CostService(dao, () -> ts);
        var summary = service.day(LocalDate.now());

        assertThat(summary.totalCost()).isCloseTo(0.75, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(summary.calls()).isEqualTo(3);
        assertThat(summary.failures()).isEqualTo(1);
        assertThat(summary.costByModel()).containsEntry("deepseek-chat", 0.75);
    }
}
