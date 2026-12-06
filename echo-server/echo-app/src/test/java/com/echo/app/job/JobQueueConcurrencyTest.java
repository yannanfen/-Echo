package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobType;
import com.echo.testkit.FakeClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** 完成判据：8 线程 × 1000 任务，每个任务恰好执行 1 次。 */
class JobQueueConcurrencyTest {

    private static final int JOBS = 1000;
    private static final int WORKERS = 8;

    @TempDir
    Path tempDir;

    @Test
    @Timeout(180)
    void everyJobRunsExactlyOnce() throws Exception {
        JobQueueEnv env = JobQueueEnv.sqlite(tempDir, new FakeClock(1_700_000_000_000L));
        for (int i = 0; i < JOBS; i++) {
            env.queue().enqueue(JobSpec.of(JobType.INDEX, "{\"i\":" + i + "}"));
        }

        Map<String, AtomicInteger> executions = new ConcurrentHashMap<>();
        AtomicInteger total = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(WORKERS);

        for (int w = 0; w < WORKERS; w++) {
            String workerId = "w" + w;
            Thread t = new Thread(() -> {
                try {
                    while (total.get() < JOBS) {
                        Job job = env.queue().claim(workerId).orElse(null);
                        if (job == null) {
                            Thread.sleep(2);
                            continue;
                        }
                        executions.computeIfAbsent(job.id(), k -> new AtomicInteger()).incrementAndGet();
                        env.queue().succeed(job.id());
                        total.incrementAndGet();
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                } finally {
                    done.countDown();
                }
            }, workerId);
            t.setDaemon(true);
            t.start();
        }

        assertThat(done.await(170, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(failure.get()).isNull();
        assertThat(total.get()).isEqualTo(JOBS);
        assertThat(executions).hasSize(JOBS);
        assertThat(executions.values()).allSatisfy(c -> assertThat(c.get()).isEqualTo(1));
        assertThat(env.queue().claim("w-after")).isEmpty();
    }
}