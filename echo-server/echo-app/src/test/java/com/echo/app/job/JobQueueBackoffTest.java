package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import com.echo.testkit.FakeClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** 退避曲线与死信落库（只在真实实现上验证，内存实现没有 dead_letter 表）。 */
class JobQueueBackoffTest {

    @TempDir
    Path tempDir;

    @Test
    void backoffDoublesWithTwentyPercentJitter() {
        long base = 10_000L;
        for (int attempts = 1; attempts <= 6; attempts++) {
            long mid = Backoff.delayMs(attempts, 0.5d);
            assertThat(mid).isEqualTo(base << (attempts - 1));
            assertThat(Backoff.delayMs(attempts, 0.0d)).isEqualTo(Math.round(mid * 0.8d));
            assertThat(Backoff.delayMs(attempts, 1.0d - 1e-9)).isEqualTo(Math.round(mid * 1.2d));
        }
    }

    @Test
    void retryDelaysFollowTheCurve() {
        FakeClock clock = new FakeClock(1_700_000_000_000L);
        JobQueueEnv e = JobQueueEnv.sqlite(tempDir, clock);
        e.queue().enqueue(new JobSpec(JobType.TRANSCRIBE, "{}", null, 6, 0));
        Job job = e.queue().claim("w1").orElseThrow();

        long[] gaps = new long[5];
        for (int i = 0; i < 5; i++) {
            long before = clock.nowMs();
            e.queue().fail(job.id(), "w1", "ASR", "失败" + i, true);
            Job stored = e.impl().dao().findById(job.id()).orElseThrow();
            gaps[i] = stored.nextRunAtMs() - before;
            clock.advance(stored.nextRunAtMs() - clock.nowMs() + 1);
            job = e.queue().claim("w1").orElseThrow();
        }
        for (int i = 0; i < 5; i++) {
            long base = 10_000L << i;
            assertThat(gaps[i]).isBetween((long) (base * 0.8), (long) (base * 1.2));
        }

        // 第 6 次失败 = 次数耗尽，直接进死信，不再安排下一次重试
        e.queue().fail(job.id(), "w1", "ASR", "最后一次", true);
        assertThat(e.queue().status(job.id())).isEqualTo(JobStatus.DEAD);
        assertThat(e.impl().dao().listDeadLetters(10)).hasSize(1);
        assertThat(e.queue().claim("w1")).isEmpty();    }

    @Test
    void nonRetryableFailureAlsoWritesDeadLetter() {
        JobQueueEnv e = JobQueueEnv.sqlite(tempDir, new FakeClock(1_700_000_000_000L));
        e.queue().enqueue(new JobSpec(JobType.ARCHIVE, "{}", null, 3, 0));
        Job job = e.queue().claim("w1").orElseThrow();
        e.queue().fail(job.id(), "w1", "BAD_PATH", "路径非法", false);
        assertThat(e.queue().status(job.id())).isEqualTo(JobStatus.FAILED);
        assertThat(e.impl().dao().listDeadLetters(10)).hasSize(1);
        assertThat(e.impl().dao().findById(job.id())).isPresent();
    }
}