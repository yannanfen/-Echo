package com.echo.testkit;

import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 任务队列契约。数据库实现（M2）必须跑通同一组用例——
 * 这就是「Fake 能用」不等于「真实现能用」的那道闸门。
 */
class JobQueueContractTest {

    private static final long T0 = 1_767_196_800_000L;

    private FakeClock clock;
    private JobQueue queue;

    @BeforeEach
    void setUp() {
        clock = new FakeClock(T0);
        queue = new FakeJobQueue(clock, new FakeIdGen());
    }

    private String enqueueDefault() {
        return queue.enqueue(JobSpec.of(JobType.TRANSCRIBE, "{\"assetId\":\"a1\"}"));
    }

    @Test
    void enqueueThenClaimOnce() {
        String id = enqueueDefault();
        Optional<Job> first = queue.claim("w1");
        assertTrue(first.isPresent(), "应当能领取到任务");
        Job job = first.get();
        assertEquals(id, job.id());
        assertEquals(JobStatus.RUNNING, job.status());
        assertEquals(1, job.attempts());
        assertEquals("w1", job.lockedBy());
        assertTrue(queue.claim("w2").isEmpty(), "同一任务不能被两个 worker 同时领取");
    }

    @Test
    void delayedJobIsNotClaimableBeforeDueTime() {
        queue.enqueue(JobSpec.of(JobType.SUMMARIZE, "{}").withDelay(60_000L));
        assertTrue(queue.claim("w1").isEmpty());
        clock.advance(60_000L);
        assertTrue(queue.claim("w1").isPresent());
    }

    @Test
    void idempotencyKeyDeduplicatesActiveJobs() {
        String a = queue.enqueue(JobSpec.idempotent(JobType.INDEX, "{}", "note:1:v1"));
        String b = queue.enqueue(JobSpec.idempotent(JobType.INDEX, "{}", "note:1:v1"));
        assertEquals(a, b, "同一个幂等键不应产生第二个任务");
        queue.claim("w1");
        queue.succeed(a);
        String c = queue.enqueue(JobSpec.idempotent(JobType.INDEX, "{}", "note:1:v1"));
        assertFalse(a.equals(c), "任务终结后同一幂等键可以重新入队");
    }

    @Test
    void heartbeatKeepsLeaseAndExpiredLeaseIsReclaimed() {
        String id = enqueueDefault();
        Job claimed = queue.claim("w1").orElseThrow();
        assertTrue(queue.heartbeat(id, "w1"));
        assertFalse(queue.heartbeat(id, "w2"), "别的 worker 不能续租");
        clock.advance(FakeJobQueue.LEASE_MS + 1);
        assertFalse(queue.stillOwner(id, "w1"), "租约过期后不再是 owner");
        assertEquals(1, queue.reclaimExpired(), "过期任务应被回收");
        assertNotNull(queue.claim("w3").orElse(null), "回收后应能被其他 worker 领取");
    }

    @Test
    void retryableFailureBacksOffAndThenDeadWhenExhausted() {
        String id = queue.enqueue(new JobSpec(JobType.TRANSCRIBE, "{}", null, 2, 0L));
        queue.claim("w1").orElseThrow();
        queue.fail(id, "w1", "ASR_TIMEOUT", "超时", true);
        assertEquals(JobStatus.PENDING, queue.status(id));
        assertTrue(queue.claim("w1").isEmpty(), "退避期内不能立即重试");
        clock.advance(6_000L);
        queue.claim("w1").orElseThrow();
        queue.fail(id, "w1", "ASR_TIMEOUT", "超时", true);
        assertEquals(JobStatus.DEAD, queue.status(id), "重试用尽应进入 DEAD");
    }

    @Test
    void nonRetryableFailureIsFailedAndLeaseLoserCannotWrite() {
        String id = enqueueDefault();
        queue.claim("w1").orElseThrow();
        queue.fail(id, "w2", "X", "别的 worker", true);
        assertEquals(JobStatus.RUNNING, queue.status(id), "非 owner 的失败上报应被忽略");
        queue.fail(id, "w1", "BAD_AUDIO", "文件损坏", false);
        assertEquals(JobStatus.FAILED, queue.status(id));
    }
}