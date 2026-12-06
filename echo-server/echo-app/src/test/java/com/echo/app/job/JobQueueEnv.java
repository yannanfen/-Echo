package com.echo.app.job;

import com.echo.port.Clock;
import com.echo.port.JobQueue;
import com.echo.testkit.FakeClock;
import com.echo.testkit.FakeIdGen;
import com.echo.testkit.FakeJobQueue;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.sqlite.SQLiteConfig;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.sql.Connection;

/** 测试夹具：同一个 JobQueue 语义，两种实现（内存 / SQLite）。 */
public record JobQueueEnv(JobQueue queue, JobQueueImpl impl, FakeClock clock, Path dbFile) {

    public static final long LEASE_MS = 60_000L;

    public static JobQueueEnv inMemory() {
        FakeClock clock = new FakeClock(1_700_000_000_000L);
        return new JobQueueEnv(new FakeJobQueue(clock, new FakeIdGen()), null, clock, null);
    }

    public static JobQueueEnv sqlite(Path dir, FakeClock clock) {
        Path db = dir.resolve("job-" + System.nanoTime() + ".db");
        SQLiteConfig cfg = new SQLiteConfig();
        cfg.setBusyTimeout(15_000);
        cfg.setJournalMode(SQLiteConfig.JournalMode.WAL);
        cfg.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        DataSource ds = new SimpleDriverDataSource(new org.sqlite.JDBC(), "jdbc:sqlite:" + db,
                cfg.toProperties());
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("db/sqlite/schema.sql"));
        } catch (Exception e) {
            throw new IllegalStateException("初始化测试库失败", e);
        }
        JdbcJobDao dao = new JdbcJobDao(ds, LEASE_MS);
        JobQueueImpl queue = new JobQueueImpl(dao, clock, new FakeIdGen(), LEASE_MS);
        return new JobQueueEnv(queue, queue, clock, db);
    }
}