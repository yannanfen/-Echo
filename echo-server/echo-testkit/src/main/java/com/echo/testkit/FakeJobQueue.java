package com.echo.testkit;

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
 * 内存任务队列，语义与数据库实现的对齐点：
 * 1) 同一 idempotencyKey 在未终结前只允许一个任务；
 * 2) 领取即把 attempts+1 并写入租约（LEASE_MS），租约过期可被回收；
 * 3) 失主（心跳/判活失败）的任务不能再改状态；
 * 4) 可重试失败退回 PENDING 并指数退避；不可重试 → FAILED；重试用尽 → DEAD。
 */
public class FakeJobQueue implements JobQueue {

    public static final long LEASE_MS = 60_000L;
    private static final long BACKOFF_BASE_MS = 5_000L;
    private static final long BACKOFF_MAX_MS = 300_000L;

    private final Clock clock;
    private final IdGen idGen;
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private final Map<String, String> idemIndex = new HashMap<>();

    public FakeJobQueue(Clock clock, IdGen idGen) {
        this.clock = clock;
        this.idGen = idGen;
    }

    @Override
    public synchronized String enqueue(JobSpec spec) {
        String key = spec.idempotencyKey();
        if (key != null) {
            String existingId = idemIndex.get(key);
            if (existingId != null) {
                Job existing = jobs.get(existingId);
                if (existing != null && !isTerminal(existing.status())) {
                    return existingId;
                }
            }
        }
        String id = idGen.nextId();
        long now = clock.nowMs();
        Job job = new Job(id, spec.type(), spec.payload(), JobStatus.PENDING, 0,
                spec.maxAttempts(), now + spec.delayMs(), null, 0L, key, now, now, null);
        jobs.put(id, job);
        if (key != null) {
            idemIndex.put(key, id);
        }
        return id;
    }

    @Override
    public synchronized Optional<Job> claim(String workerId) {
        long now = clock.nowMs();
        Job best = null;
        for (Job job : jobs.values()) {
            if (job.status() == JobStatus.PENDING && job.nextRunAtMs() <= now) {
                if (best == null || job.nextRunAtMs() < best.nextRunAtMs()) {
                    best = job;
                }
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        Job claimed = new Job(best.id(), best.type(), best.payload(), JobStatus.RUNNING,
                best.attempts() + 1, best.maxAttempts(), best.nextRunAtMs(), workerId,
                now + LEASE_MS, best.idempotencyKey(), best.createdAtMs(), now, best.lastError());
        jobs.put(claimed.id(), claimed);
        return Optional.of(claimed);
    }

    @Override
    public synchronized boolean heartbeat(String jobId, String workerId) {
        Job job = jobs.get(jobId);
        if (job == null || job.status() != JobStatus.RUNNING || !workerId.equals(job.lockedBy())) {
            return false;
        }
        jobs.put(jobId, withLease(job, workerId, clock.nowMs() + LEASE_MS));
        return true;
    }

    @Override
    public synchronized boolean stillOwner(String jobId, String workerId) {
        Job job = jobs.get(jobId);
        return job != null && job.status() == JobStatus.RUNNING
                && workerId.equals(job.lockedBy())
                && job.lockedUntilMs() > clock.nowMs();
    }

    @Override
    public synchronized void succeed(String jobId) {
        Job job = jobs.get(jobId);
        if (job == null || !isOwnedAndRunning(job)) {
            return;
        }
        jobs.put(jobId, new Job(job.id(), job.type(), job.payload(), JobStatus.SUCCEEDED,
                job.attempts(), job.maxAttempts(), job.nextRunAtMs(), null, 0L,
                job.idempotencyKey(), job.createdAtMs(), clock.nowMs(), job.lastError()));
    }

    @Override
    public synchronized void fail(String jobId, String workerId, String errorCode,
                                  String errorMessage, boolean retryable) {
        Job job = jobs.get(jobId);
        if (job == null || !isOwnedAndRunning(job) || !workerId.equals(job.lockedBy())) {
            return;
        }
        long now = clock.nowMs();
        String error = errorCode + ": " + errorMessage;
        JobStatus next;
        long nextRunAt = job.nextRunAtMs();
        if (!retryable) {
            next = JobStatus.FAILED;
        } else if (job.attempts() >= job.maxAttempts()) {
            next = JobStatus.DEAD;
        } else {
            next = JobStatus.PENDING;
            long backoff = Math.min(BACKOFF_MAX_MS, BACKOFF_BASE_MS << Math.min(6, job.attempts() - 1));
            nextRunAt = now + backoff;
        }
        jobs.put(jobId, new Job(job.id(), job.type(), job.payload(), next, job.attempts(),
                job.maxAttempts(), nextRunAt, null, 0L, job.idempotencyKey(),
                job.createdAtMs(), now, error));
    }

    @Override
    public synchronized int reclaimExpired() {
        long now = clock.nowMs();
        int count = 0;
        for (Job job : jobs.values()) {
            if (job.status() == JobStatus.RUNNING && job.lockedUntilMs() < now) {
                jobs.put(job.id(), new Job(job.id(), job.type(), job.payload(), JobStatus.PENDING,
                        job.attempts(), job.maxAttempts(), now, null, 0L,
                        job.idempotencyKey(), job.createdAtMs(), now,
                        "租约过期回收"));
                count++;
            }
        }
        return count;
    }

    @Override
    public synchronized JobStatus status(String jobId) {
        Job job = jobs.get(jobId);
        return job == null ? null : job.status();
    }

    private boolean isOwnedAndRunning(Job job) {
        return job.status() == JobStatus.RUNNING;
    }

    private static boolean isTerminal(JobStatus status) {
        return status == JobStatus.SUCCEEDED || status == JobStatus.FAILED || status == JobStatus.DEAD;
    }

    private static Job withLease(Job job, String workerId, long untilMs) {
        return new Job(job.id(), job.type(), job.payload(), job.status(), job.attempts(),
                job.maxAttempts(), job.nextRunAtMs(), workerId, untilMs,
                job.idempotencyKey(), job.createdAtMs(), job.updatedAtMs(), job.lastError());
    }
}