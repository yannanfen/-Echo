package com.echo.app.infra;

import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 过渡实现：M2 的 JDBC 版队列就位前，先让 M1 能投递任务并跑通端到端。
 * 语义与 FakeJobQueue 一致，M2 完成后由 JdbcJobQueue 替换（见 m2-job.md T2.1）。
 */
public class InMemoryJobQueue implements JobQueue {

    public static final long LEASE_MS = 60_000L;

    private final Clock clock;
    private final IdGen idGen;
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private final Map<String, String> idem = new HashMap<>();

    public InMemoryJobQueue(Clock clock, IdGen idGen) {
        this.clock = clock;
        this.idGen = idGen;
    }

    @Override
    public synchronized String enqueue(JobSpec spec) {
        if (spec.idempotencyKey() != null) {
            String existing = idem.get(spec.idempotencyKey());
            if (existing != null) {
                Job j = jobs.get(existing);
                if (j != null && j.status() != JobStatus.SUCCEEDED && j.status() != JobStatus.FAILED
                        && j.status() != JobStatus.DEAD) {
                    return existing;
                }
            }
        }
        String id = idGen.nextId();
        long now = clock.nowMs();
        jobs.put(id, new Job(id, spec.type(), spec.payload(), JobStatus.PENDING, 0, spec.maxAttempts(),
                now + spec.delayMs(), null, 0L, spec.idempotencyKey(), now, now, null));
        if (spec.idempotencyKey() != null) {
            idem.put(spec.idempotencyKey(), id);
        }
        return id;
    }

    @Override
    public synchronized Optional<Job> claim(String workerId) {
        long now = clock.nowMs();
        for (Map.Entry<String, Job> e : jobs.entrySet()) {
            Job j = e.getValue();
            if (j.status() == JobStatus.PENDING && j.nextRunAtMs() <= now) {
                Job claimed = new Job(j.id(), j.type(), j.payload(), JobStatus.RUNNING, j.attempts() + 1,
                        j.maxAttempts(), j.nextRunAtMs(), workerId, now + LEASE_MS, j.idempotencyKey(),
                        j.createdAtMs(), now, j.lastError());
                jobs.put(j.id(), claimed);
                return Optional.of(claimed);
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized boolean heartbeat(String jobId, String workerId) {
        Job j = jobs.get(jobId);
        if (j == null || j.status() != JobStatus.RUNNING || !workerId.equals(j.lockedBy())) {
            return false;
        }
        jobs.put(jobId, new Job(j.id(), j.type(), j.payload(), j.status(), j.attempts(), j.maxAttempts(),
                j.nextRunAtMs(), workerId, clock.nowMs() + LEASE_MS, j.idempotencyKey(),
                j.createdAtMs(), clock.nowMs(), j.lastError()));
        return true;
    }

    @Override
    public synchronized boolean stillOwner(String jobId, String workerId) {
        Job j = jobs.get(jobId);
        return j != null && j.status() == JobStatus.RUNNING && workerId.equals(j.lockedBy())
                && j.lockedUntilMs() > clock.nowMs();
    }

    @Override
    public synchronized void succeed(String jobId) {
        Job j = jobs.get(jobId);
        if (j == null) {
            return;
        }
        jobs.put(jobId, new Job(j.id(), j.type(), j.payload(), JobStatus.SUCCEEDED, j.attempts(),
                j.maxAttempts(), j.nextRunAtMs(), null, 0L, j.idempotencyKey(), j.createdAtMs(),
                clock.nowMs(), j.lastError()));
    }

    @Override
    public synchronized void fail(String jobId, String workerId, String errorCode, String errorMessage,
                                  boolean retryable) {
        Job j = jobs.get(jobId);
        if (j == null || j.status() != JobStatus.RUNNING || !workerId.equals(j.lockedBy())) {
            return;
        }
        JobStatus next = !retryable ? JobStatus.FAILED
                : j.attempts() >= j.maxAttempts() ? JobStatus.DEAD : JobStatus.PENDING;
        jobs.put(jobId, new Job(j.id(), j.type(), j.payload(), next, j.attempts(), j.maxAttempts(),
                clock.nowMs() + 5_000L, null, 0L, j.idempotencyKey(), j.createdAtMs(), clock.nowMs(),
                errorCode + ": " + errorMessage));
    }

    @Override
    public synchronized int reclaimExpired() {
        long now = clock.nowMs();
        int n = 0;
        for (Job j : jobs.values()) {
            if (j.status() == JobStatus.RUNNING && j.lockedUntilMs() < now) {
                jobs.put(j.id(), new Job(j.id(), j.type(), j.payload(), JobStatus.PENDING, j.attempts(),
                        j.maxAttempts(), now, null, 0L, j.idempotencyKey(), j.createdAtMs(), now,
                        "租约过期回收"));
                n++;
            }
        }
        return n;
    }

    @Override
    public synchronized JobStatus status(String jobId) {
        Job j = jobs.get(jobId);
        return j == null ? null : j.status();
    }

    /** 测试与调试用：当前所有任务快照。 */
    public synchronized java.util.List<Job> snapshot() {
        return java.util.List.copyOf(jobs.values());
    }
}