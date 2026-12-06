package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** job / dead_letter 两张表的读写。方言差异封装在实现里。 */
public interface JobDao {

    Optional<String> findIdByIdempotencyKey(String key);

    void insert(Job job);

    Optional<Job> findById(String id);

    /** 取一个到期任务并置为 RUNNING（原子），没有则空。 */
    Optional<Job> claimNext(String workerId, long nowMs);

    /** 续约：只有当前持有者能续。 */
    boolean renewLease(String jobId, String workerId, long nowMs);

    boolean markSucceeded(String jobId, long nowMs);

    /**
     * @param status 下次状态（PENDING 重试 / FAILED 不可重试 / DEAD 超次数）
     */
    boolean markFailed(String jobId, String workerId, JobStatus status, String error,
                       long nextRunAtMs, long nowMs);

    /** 回收心跳超时的 RUNNING 任务，返回条数。 */
    int reclaimExpired(long nowMs);

    List<Job> list(JobStatus status, int limit);

    Map<String, Integer> countByStatus();

    List<DeadLetter> listDeadLetters(int limit);

    void insertDeadLetter(DeadLetter letter);

    Optional<Job> findLatestByIdempotencyKey(String key);
}