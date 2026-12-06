package com.echo.app.job;

import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import com.echo.testkit.FakeClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** 时钟驱动的场景：不 sleep，直接拨表。 */
class JobQueueClockTest {

    @TempDir
    Path tempDir;

    @Test
    void reclaimAfterLeaseExpiryAndReclaimRun() {
        FakeClock clock = new FakeClock(1_700_000_000_000L);
        JobQueueEnv env = JobQueueEnv.sqlite(tempDir, clock);
        String id = env.queue().enqueue(JobSpec.of(JobType.SUMMARIZE, "{}"));
        env.queue().claim("w1");

        clock.advance(91_000);
        assertThat(new JobReclaimer(env.queue()).reclaimNow()).isEqualTo(1);
        assertThat(env.queue().status(id)).isEqualTo(JobStatus.PENDING);
        assertThat(env.impl().dao().findById(id).orElseThrow().lockedBy()).isNull();
        assertThat(env.queue().claim("w2")).isPresent();
    }

    @Test
    void jobIsNotClaimableBeforeItsNextRunTime() {
        FakeClock clock = new FakeClock(1_700_000_000_000L);
        JobQueueEnv env = JobQueueEnv.sqlite(tempDir, clock);
        env.queue().enqueue(JobSpec.of(JobType.INDEX, "{}").withDelay(3_600_000));
        assertThat(env.queue().claim("w1")).isEmpty();
        clock.advance(3_600_001);
        assertThat(env.queue().claim("w1")).isPresent();
    }
}