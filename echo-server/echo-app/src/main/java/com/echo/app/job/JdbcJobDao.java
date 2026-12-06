package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 任务表 JDBC 实现。取任务的原子性靠两种方言各自的机制：
 * <ul>
 *   <li>MySQL：{@code SELECT ... FOR UPDATE SKIP LOCKED} 在事务里锁住一行，别的 worker 直接跳过；</li>
 *   <li>SQLite：条件 UPDATE 做 CAS（{@code WHERE status='PENDING'} 命中才生效），
 *       单条语句本身原子，比 {@code BEGIN IMMEDIATE} 把所有取任务串行化更轻。</li>
 * </ul>
 */
public class JdbcJobDao implements JobDao {

    private static final RowMapper<Job> JOB_ROW = (rs, i) -> new Job(
            rs.getString("id"),
            JobType.valueOf(rs.getString("type")),
            rs.getString("payload"),
            JobStatus.valueOf(rs.getString("status")),
            rs.getInt("attempts"),
            rs.getInt("max_attempts"),
            rs.getLong("next_run_at"),
            rs.getString("worker"),
            rs.getLong("heartbeat_at"),
            rs.getString("idempotency_key"),
            rs.getLong("created_at"),
            rs.getLong("updated_at"),
            rs.getString("last_error"));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final boolean mysql;
    private final long leaseMs;

    public JdbcJobDao(DataSource dataSource, long leaseMs) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        this.mysql = detectMysql(dataSource);
        this.leaseMs = leaseMs;
    }

    private static boolean detectMysql(DataSource dataSource) {
        try (Connection c = dataSource.getConnection()) {
            String product = c.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
            return product.contains("mysql") || product.contains("mariadb");
        } catch (SQLException e) {
            throw new IllegalStateException("无法探测数据库方言", e);
        }
    }

    public boolean isMysql() {
        return mysql;
    }

    @Override
    public Optional<String> findIdByIdempotencyKey(String key) {
        List<String> ids = jdbc.queryForList(
                "SELECT id FROM job WHERE idempotency_key = ? LIMIT 1", String.class, key);
        return ids.stream().findFirst();
    }

    @Override
    public Optional<Job> findLatestByIdempotencyKey(String key) {
        return jdbc.query("SELECT * FROM job WHERE idempotency_key = ? LIMIT 1", JOB_ROW, key)
                .stream().findFirst();
    }

    @Override
    public void insert(Job job) {
        try {
            jdbc.update("INSERT INTO job (id, type, payload, status, attempts, max_attempts, next_run_at,"
                            + " heartbeat_at, worker, idempotency_key, last_error, created_at, updated_at)"
                            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    job.id(), job.type().name(), job.payload(), job.status().name(), job.attempts(),
                    job.maxAttempts(), job.nextRunAtMs(), job.lockedUntilMs(), job.lockedBy(),
                    job.idempotencyKey(), job.lastError(), job.createdAtMs(), job.updatedAtMs());
        } catch (DuplicateKeyException e) {
            // 并发入队同一 idempotencyKey：唯一索引兜底，调用方会回查原 id
            throw e;
        }
    }

    @Override
    public Optional<Job> findById(String id) {
        return jdbc.query("SELECT * FROM job WHERE id = ?", JOB_ROW, id).stream().findFirst();
    }

    @Override
    public Optional<Job> claimNext(String workerId, long nowMs) {
        return mysql ? claimMysql(workerId, nowMs) : claimSqlite(workerId, nowMs);
    }

    private Optional<Job> claimMysql(String workerId, long nowMs) {
        return tx.execute(status -> {
            List<String> ids = jdbc.queryForList(
                    "SELECT id FROM job WHERE status = 'PENDING' AND next_run_at <= ?"
                            + " ORDER BY next_run_at LIMIT 1 FOR UPDATE SKIP LOCKED", String.class, nowMs);
            if (ids.isEmpty()) {
                return Optional.<Job>empty();
            }
            String id = ids.get(0);
            jdbc.update("UPDATE job SET status = 'RUNNING', worker = ?, heartbeat_at = ?,"
                            + " attempts = attempts + 1, updated_at = ? WHERE id = ? AND status = 'PENDING'",
                    workerId, nowMs + leaseMs, nowMs, id);
            return findById(id);
        });
    }

    private Optional<Job> claimSqlite(String workerId, long nowMs) {
        for (int round = 0; round < 5; round++) {
            List<String> ids = jdbc.queryForList(
                    "SELECT id FROM job WHERE status = 'PENDING' AND next_run_at <= ?"
                            + " ORDER BY next_run_at LIMIT 20", String.class, nowMs);
            for (String id : ids) {
                int n = jdbc.update("UPDATE job SET status = 'RUNNING', worker = ?, heartbeat_at = ?,"
                                + " attempts = attempts + 1, updated_at = ?"
                                + " WHERE id = ? AND status = 'PENDING' AND next_run_at <= ?",
                        workerId, nowMs + leaseMs, nowMs, id, nowMs);
                if (n == 1) {
                    return findById(id);
                }
            }
            if (ids.isEmpty()) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean renewLease(String jobId, String workerId, long nowMs) {
        // heartbeat_at 存的是"租约到期时刻"（now + lease），回收时只需比 now
        return jdbc.update("UPDATE job SET heartbeat_at = ?, updated_at = ?"
                + " WHERE id = ? AND worker = ? AND status = 'RUNNING'", nowMs + leaseMs, nowMs, jobId, workerId) == 1;
    }

    @Override
    public boolean markSucceeded(String jobId, long nowMs) {
        return jdbc.update("UPDATE job SET status = 'SUCCEEDED', worker = NULL, heartbeat_at = 0,"
                + " updated_at = ? WHERE id = ? AND status = 'RUNNING'", nowMs, jobId) == 1;
    }

    @Override
    public boolean markFailed(String jobId, String workerId, JobStatus status, String error,
                              long nextRunAtMs, long nowMs) {
        return jdbc.update("UPDATE job SET status = ?, worker = NULL, heartbeat_at = 0,"
                        + " next_run_at = ?, last_error = ?, updated_at = ?"
                        + " WHERE id = ? AND worker = ? AND status = 'RUNNING'",
                status.name(), nextRunAtMs, error, nowMs, jobId, workerId) == 1;
    }

    @Override
    public int reclaimExpired(long nowMs) {
        return jdbc.update("UPDATE job SET status = 'PENDING', worker = NULL, heartbeat_at = 0,"
                        + " next_run_at = ?, updated_at = ?"
                        + " WHERE status = 'RUNNING' AND heartbeat_at < ?",
                nowMs, nowMs, nowMs);
    }

    @Override
    public List<Job> list(JobStatus status, int limit) {
        if (status == null) {
            return jdbc.query("SELECT * FROM job ORDER BY created_at DESC LIMIT ?", JOB_ROW, limit);
        }
        return jdbc.query("SELECT * FROM job WHERE status = ? ORDER BY created_at DESC LIMIT ?",
                JOB_ROW, status.name(), limit);
    }

    @Override
    public Map<String, Integer> countByStatus() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (JobStatus s : JobStatus.values()) {
            out.put(s.name(), 0);
        }
        jdbc.query("SELECT status, COUNT(*) AS n FROM job GROUP BY status", rs -> {
            out.put(rs.getString("status"), rs.getInt("n"));
        });
        return out;
    }

    @Override
    public List<DeadLetter> listDeadLetters(int limit) {
        return jdbc.query("SELECT * FROM dead_letter ORDER BY created_at DESC LIMIT ?", (rs, i) -> new DeadLetter(
                rs.getString("id"), rs.getString("job_id"), rs.getString("type"), rs.getString("payload"),
                rs.getString("error"), rs.getInt("attempts"), rs.getLong("created_at")), limit);
    }

    @Override
    public void insertDeadLetter(DeadLetter d) {
        jdbc.update("INSERT INTO dead_letter (id, job_id, type, payload, error, attempts, created_at)"
                        + " VALUES (?,?,?,?,?,?,?)",
                d.id(), d.jobId(), d.type(), d.payload(), d.error(), d.attempts(), d.createdAtMs());
    }
}