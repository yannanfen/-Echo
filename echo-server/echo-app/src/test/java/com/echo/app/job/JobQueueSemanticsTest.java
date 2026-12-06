package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import com.echo.testkit.FakeClock;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 同一套语义，跑在内存实现和 SQLite 实现上——两者行为必须一致。 */
class JobQueueSemanticsTest {

    @TempDir
    Path tempDir;

    private JobQueueEnv env(String kind) {
        return "memory".equals(kind) ? JobQueueEnv.inMemory()
                : JobQueueEnv.sqlite(tempDir, new FakeClock(1_700_000_000_000L));
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void enqueueIsIdempotentByKey(String kind) {
        JobQueueEnv e = env(kind);
        String a = e.queue().enqueue(JobSpec.idempotent(JobType.TRANSCRIBE, "{\"assetId\":\"1\"}", "k1"));
        String b = e.queue().enqueue(JobSpec.idempotent(JobType.TRANSCRIBE, "{\"assetId\":\"1\"}", "k1"));
        assertThat(b).isEqualTo(a);
        assertThat(e.queue().status(a)).isEqualTo(JobStatus.PENDING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void claimTakesOwnershipAndSecondClaimDoesNotSeeIt(String kind) {
        JobQueueEnv e = env(kind);
        String id = e.queue().enqueue(JobSpec.of(JobType.SUMMARIZE, "{\"meetingId\":\"m1\"}"));
        Job job = e.queue().claim("w1").orElseThrow();
        assertThat(job.id()).isEqualTo(id);
        assertThat(job.attempts()).isEqualTo(1);
        assertThat(job.lockedBy()).isEqualTo("w1");
        assertThat(e.queue().claim("w2")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void heartbeatOnlyWorksForTheOwner(String kind) {
        JobQueueEnv e = env(kind);
        e.queue().enqueue(JobSpec.of(JobType.INDEX, "{}"));
        Job job = e.queue().claim("w1").orElseThrow();
        assertThat(e.queue().heartbeat(job.id(), "w2")).isFalse();
        assertThat(e.queue().heartbeat(job.id(), "w1")).isTrue();
        assertThat(e.queue().stillOwner(job.id(), "w1")).isTrue();
        assertThat(e.queue().stillOwner(job.id(), "w2")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void successIsTerminal(String kind) {
        JobQueueEnv e = env(kind);
        e.queue().enqueue(JobSpec.of(JobType.ARCHIVE, "{}"));
        Job job = e.queue().claim("w1").orElseThrow();
        e.queue().succeed(job.id());
        assertThat(e.queue().status(job.id())).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(e.queue().claim("w2")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void retryableFailureGoesBackToPendingWithLaterRunTime(String kind) {
        JobQueueEnv e = env(kind);
        e.queue().enqueue(JobSpec.of(JobType.TRANSCRIBE, "{}"));
        Job job = e.queue().claim("w1").orElseThrow();
        long before = e.clock().nowMs();
        e.queue().fail(job.id(), "w1", "ASR", "模型超时", true);
        assertThat(e.queue().status(job.id())).isEqualTo(JobStatus.PENDING);
        assertThat(e.queue().claim("w2")).isEmpty();
        e.clock().advance(400_000);
        Job again = e.queue().claim("w2").orElseThrow();
        assertThat(again.id()).isEqualTo(job.id());
        assertThat(again.attempts()).isEqualTo(2);
        assertThat(again.nextRunAtMs()).isGreaterThanOrEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void nonRetryableFailureIsFailed(String kind) {
        JobQueueEnv e = env(kind);
        e.queue().enqueue(JobSpec.of(JobType.TRANSCRIBE, "{}"));
        Job job = e.queue().claim("w1").orElseThrow();
        e.queue().fail(job.id(), "w1", "BAD_INPUT", "不是音频", false);
        assertThat(e.queue().status(job.id())).isEqualTo(JobStatus.FAILED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void exhaustedRetriesBecomeDead(String kind) {
        JobQueueEnv e = env(kind);
        e.queue().enqueue(new JobSpec(JobType.TRANSCRIBE, "{}", null, 1, 0));
        Job job = e.queue().claim("w1").orElseThrow();
        e.queue().fail(job.id(), "w1", "ASR", "挂了", true);
        assertThat(e.queue().status(job.id())).isEqualTo(JobStatus.DEAD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void reclaimRestoresRunningJobs(String kind) {
        JobQueueEnv e = env(kind);
        String id = e.queue().enqueue(JobSpec.of(JobType.SUMMARIZE, "{}"));
        e.queue().claim("w1");
        e.clock().advance(JobQueueEnv.LEASE_MS + 1_000);
        assertThat(e.queue().stillOwner(id, "w1")).isFalse();
        assertThat(e.queue().reclaimExpired()).isEqualTo(1);
        assertThat(e.queue().status(id)).isEqualTo(JobStatus.PENDING);
        Job reclaimed = e.queue().claim("w2").orElseThrow();
        assertThat(reclaimed.id()).isEqualTo(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "sqlite"})
    void claimsFromOneBatchAreDisjoint(String kind) {
        JobQueueEnv e = env(kind);
        for (int i = 0; i < 20; i++) {
            e.queue().enqueue(JobSpec.of(JobType.INDEX, "{\"i\":" + i + "}"));
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            String id = e.queue().claim(i % 2 == 0 ? "w1" : "w2").orElseThrow().id();
            assertThat(seen.add(id)).isTrue();
        }
        assertThat(e.queue().claim("w1")).isEmpty();
    }
}