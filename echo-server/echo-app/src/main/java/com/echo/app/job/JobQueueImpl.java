package com.echo.app.job;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;

import java.util.Optional;

/**
 * 数据库版任务队列。所有状态迁移都是条件 UPDATE（带 worker / status 前缀），
 * 因此"被回收后再回写"这类竞态不会把别人的任务覆盖掉。
 */
public class JobQueueImpl implements JobQueue {

    private final JobDao dao;
    private final Clock clock;
    private final IdGen idGen;
    private final long leaseMs;

    public JobQueueImpl(JobDao dao, Clock clock, IdGen idGen, long leaseMs) {
        this.dao = dao;
        this.clock = clock;
        this.idGen = idGen;
        this.leaseMs = leaseMs;
    }

    @Override
    public String enqueue(JobSpec spec) {
        if (spec.idempotencyKey() != null) {
            Optional<String> existing = dao.findIdByIdempotencyKey(spec.idempotencyKey());
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        long now = clock.nowMs();
        Job job = new Job(idGen.nextId(), spec.type(), spec.payload(), JobStatus.PENDING, 0,
                spec.maxAttempts(), now + spec.delayMs(), null, 0L, spec.idempotencyKey(), now, now, null);
        try {
            dao.insert(job);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 两个线程同时入队同一个幂等键：唯一索引挡住其中一个，回查原 id
            if (spec.idempotencyKey() != null) {
                return dao.findIdByIdempotencyKey(spec.idempotencyKey())
                        .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL, "幂等键冲突但查不到原任务"));
            }
            throw e;
        }
        return job.id();
    }

    @Override
    public Optional<Job> claim(String workerId) {
        return dao.claimNext(workerId, clock.nowMs());
    }

    @Override
    public boolean heartbeat(String jobId, String workerId) {
        return dao.renewLease(jobId, workerId, clock.nowMs());
    }

    @Override
    public boolean stillOwner(String jobId, String workerId) {
        return dao.findById(jobId)
                .map(j -> j.status() == JobStatus.RUNNING
                        && workerId.equals(j.lockedBy())
                        && j.lockedUntilMs() > clock.nowMs())
                .orElse(false);
    }

    @Override
    public void succeed(String jobId) {
        dao.markSucceeded(jobId, clock.nowMs());
    }

    @Override
    public void fail(String jobId, String workerId, String errorCode, String errorMessage, boolean retryable) {
        Job job = dao.findById(jobId).orElse(null);
        if (job == null || job.status() != JobStatus.RUNNING || !workerId.equals(job.lockedBy())) {
            return;
        }
        long now = clock.nowMs();
        String error = (errorCode == null ? "ERROR" : errorCode) + ": " + errorMessage;
        if (!retryable) {
            dao.markFailed(jobId, workerId, JobStatus.FAILED, error, job.nextRunAtMs(), now);
            dao.insertDeadLetter(new DeadLetter(idGen.nextId(), job.id(), job.type().name(), job.payload(),
                    error, job.attempts(), now));
            return;
        }
        if (job.attempts() >= job.maxAttempts()) {
            dao.markFailed(jobId, workerId, JobStatus.DEAD, error, job.nextRunAtMs(), now);
            dao.insertDeadLetter(new DeadLetter(idGen.nextId(), job.id(), job.type().name(), job.payload(),
                    error, job.attempts(), now));
            return;
        }
        long nextRunAt = now + Backoff.delayMs(job.attempts());
        dao.markFailed(jobId, workerId, JobStatus.PENDING, error, nextRunAt, now);
    }

    @Override
    public int reclaimExpired() {
        return dao.reclaimExpired(clock.nowMs());
    }

    @Override
    public JobStatus status(String jobId) {
        return dao.findById(jobId).map(Job::status).orElse(null);
    }

    public JobDao dao() {
        return dao;
    }

    public long leaseMs() {
        return leaseMs;
    }
}