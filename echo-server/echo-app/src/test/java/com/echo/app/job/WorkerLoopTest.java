package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import com.echo.testkit.FakeClock;
import com.echo.testkit.FakeIdGen;
import com.echo.testkit.FakeJobQueue;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class WorkerLoopTest {

    private final FakeClock clock = new FakeClock(1_700_000_000_000L);
    private final FakeJobQueue queue = new FakeJobQueue(clock, new FakeIdGen());

    @Test
    void drainsQueueAndMarksSucceeded() {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(queue.enqueue(JobSpec.of(JobType.TRANSCRIBE, "{\"i\":" + i + "}")));
        }
        AtomicInteger handled = new AtomicInteger();
        JobHandler handler = new JobHandler() {
            @Override
            public JobType type() {
                return JobType.TRANSCRIBE;
            }

            @Override
            public void handle(Job job) {
                handled.incrementAndGet();
            }
        };
        WorkerLoop loop = new WorkerLoop(queue, Map.of(JobType.TRANSCRIBE, handler), clock,
                "w1", 1, 10, 1000);
        assertThat(loop.drain(5_000)).isEqualTo(5);
        assertThat(handled.get()).isEqualTo(5);
        assertThat(ids).allSatisfy(id -> assertThat(queue.status(id)).isEqualTo(JobStatus.SUCCEEDED));
    }

    @Test
    void handlerExceptionGoesBackToPending() {
        String id = queue.enqueue(JobSpec.of(JobType.TRANSCRIBE, "{}"));
        JobHandler failing = new JobHandler() {
            @Override
            public JobType type() {
                return JobType.TRANSCRIBE;
            }

            @Override
            public void handle(Job job) {
                throw new IllegalStateException("模型 503");
            }
        };
        WorkerLoop loop = new WorkerLoop(queue, Map.of(JobType.TRANSCRIBE, failing), clock,
                "w1", 1, 10, 1000);
        loop.drain(5_000);
        assertThat(queue.status(id)).isEqualTo(JobStatus.PENDING);
    }

    @Test
    void missingHandlerFailsFast() {
        String id = queue.enqueue(JobSpec.of(JobType.ARCHIVE, "{}"));
        WorkerLoop loop = new WorkerLoop(queue, Map.of(), clock, "w1", 1, 10, 1000);
        loop.drain(5_000);
        assertThat(queue.status(id)).isEqualTo(JobStatus.FAILED);
    }
}