package com.echo.app.job;

import com.echo.port.Clock;
import com.echo.port.JobQueue;
import com.echo.port.model.Job;
import com.echo.port.model.JobType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Worker 主循环：claim → 跑 handler → 回写结果。
 * 两条安全线：执行期间定时心跳续租；写成功前再看一次 stillOwner，防止"任务已被回收，
 * 自己却把它标成成功"。
 */
public class WorkerLoop {

    private static final Logger log = LoggerFactory.getLogger(WorkerLoop.class);

    private final JobQueue queue;
    private final Map<JobType, JobHandler> handlers;
    private final Clock clock;
    private final String workerId;
    private final int threads;
    private final long pollIntervalMs;
    private final long heartbeatIntervalMs;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger processed = new AtomicInteger();
    private ExecutorService pool;
    private ScheduledExecutorService heartbeatScheduler;
    private Thread[] workers;

    public WorkerLoop(JobQueue queue, Map<JobType, JobHandler> handlers, Clock clock,
                      String workerId, int threads, long pollIntervalMs, long heartbeatIntervalMs) {
        this.queue = queue;
        this.handlers = Map.copyOf(handlers);
        this.clock = clock;
        this.workerId = workerId;
        this.threads = Math.max(1, threads);
        this.pollIntervalMs = pollIntervalMs;
        this.heartbeatIntervalMs = heartbeatIntervalMs;
    }

    @jakarta.annotation.PostConstruct
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        pool = Executors.newFixedThreadPool(threads);
        heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "echo-job-heartbeat");
            t.setDaemon(true);
            return t;
        });
        workers = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            Thread t = new Thread(this::loop, "echo-worker-" + i);
            t.setDaemon(true);
            workers[i] = t;
            t.start();
        }
        log.info("WorkerLoop 启动：workerId={} threads={}", workerId, threads);
    }

    /** 容器关停时调用：默认等 10 秒。 */
    @jakarta.annotation.PreDestroy
    public void shutdown() {
        stop(10_000);
    }

    /** 停机：不再取新任务，等手上的任务跑完（最多 awaitMs）。 */
    public void stop(long awaitMs) {
        running.set(false);
        if (pool != null) {
            pool.shutdown();
            try {
                if (!pool.awaitTermination(awaitMs, TimeUnit.MILLISECONDS)) {
                    pool.shutdownNow();
                }
            } catch (InterruptedException e) {
                pool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        if (heartbeatScheduler != null) {
            heartbeatScheduler.shutdownNow();
        }
        log.info("WorkerLoop 停止，期间处理 {} 个任务", processed.get());
    }

    public boolean isRunning() {
        return running.get();
    }

    public int processedCount() {
        return processed.get();
    }

    private void loop() {
        while (running.get()) {
            try {
                Optional<Job> claimed = queue.claim(workerId);
                if (claimed.isEmpty()) {
                    Thread.sleep(pollIntervalMs);
                    continue;
                }
                Job job = claimed.get();
                pool.submit(() -> execute(job));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                log.warn("取任务异常", e);
            }
        }
    }

    /** 同步执行一个已 claim 的任务；测试可直接调用。 */
    public void execute(Job job) {
        JobHandler handler = handlers.get(job.type());
        if (handler == null) {
            queue.fail(job.id(), workerId, "NO_HANDLER", "没有注册 " + job.type() + " 的处理器", false);
            return;
        }
        java.util.concurrent.ScheduledFuture<?> heartbeat = heartbeatScheduler == null ? null
                : heartbeatScheduler.scheduleAtFixedRate(() -> {
                    if (!queue.heartbeat(job.id(), workerId)) {
                        log.warn("任务 {} 心跳失败，可能已被回收", job.id());
                    }
                }, heartbeatIntervalMs, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
        try {
            handler.handle(job);
            if (queue.stillOwner(job.id(), workerId)) {
                queue.succeed(job.id());
                processed.incrementAndGet();
            } else {
                log.warn("任务 {} 执行完但已不归本 worker 所有，放弃回写", job.id());
            }
        } catch (Exception e) {
            log.warn("任务 {} 执行失败: {}", job.id(), e.toString());
            queue.fail(job.id(), workerId, "HANDLER", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), true);
        } finally {
            if (heartbeat != null) {
                heartbeat.cancel(false);
            }
        }
    }

    /** 测试辅助：单线程把队列里的任务跑到空（或超时），返回处理个数。 */
    public int drain(long timeoutMs) {
        long deadline = clock.nowMs() + timeoutMs;
        int n = 0;
        while (clock.nowMs() < deadline) {
            Optional<Job> claimed = queue.claim(workerId);
            if (claimed.isEmpty()) {
                break;
            }
            execute(claimed.get());
            n++;
        }
        return n;
    }
}