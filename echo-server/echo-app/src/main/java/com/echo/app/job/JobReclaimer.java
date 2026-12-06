package com.echo.app.job;

import com.echo.port.JobQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** 每 30 秒把心跳超时的 RUNNING 任务放回 PENDING——worker 被杀时靠它续跑。 */
public class JobReclaimer {

    private static final Logger log = LoggerFactory.getLogger(JobReclaimer.class);

    private final JobQueue queue;

    public JobReclaimer(JobQueue queue) {
        this.queue = queue;
    }

    @Scheduled(fixedDelayString = "${echo.job.reclaim-interval-ms:30000}")
    public void reclaim() {
        int n = queue.reclaimExpired();
        if (n > 0) {
            log.warn("回收心跳超时任务 {} 个", n);
        }
    }

    /** 测试与手动触发用。 */
    public int reclaimNow() {
        return queue.reclaimExpired();
    }
}