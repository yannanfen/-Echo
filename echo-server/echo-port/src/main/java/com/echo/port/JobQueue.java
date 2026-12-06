package com.echo.port;

import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;

import java.util.Optional;

/**
 * 任务队列端口。真实实现是数据库表（MySQL 用 SKIP LOCKED，SQLite 用 BEGIN IMMEDIATE），
 * 测试实现是内存版——两者必须跑同一套语义测试。
 *
 * 不变式：同一时刻，一个任务最多被一个 worker 持有。
 */
public interface JobQueue {

    /** 入队；同 idempotencyKey 重复入队返回已存在的任务 id。 */
    String enqueue(JobSpec spec);

    /** 取一个到期任务并加锁；没有则返回 empty。 */
    Optional<Job> claim(String workerId);

    /** 续约；返回 false 表示已被回收，调用方应立即停止执行。 */
    boolean heartbeat(String jobId, String workerId);

    boolean stillOwner(String jobId, String workerId);

    void succeed(String jobId);

    /** retryable=false 或超过最大次数 → 进死信。 */
    void fail(String jobId, String workerId, String errorCode, String errorMessage, boolean retryable);

    /** 回收心跳超时的 RUNNING 任务，返回回收条数。 */
    int reclaimExpired();

    JobStatus status(String jobId);
}