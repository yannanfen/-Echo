package com.echo.app.config;

import com.echo.app.job.JdbcJobDao;
import com.echo.app.job.JobDao;
import com.echo.app.job.JobHandler;
import com.echo.app.job.JobQueueImpl;
import com.echo.app.job.JobReclaimer;
import com.echo.app.job.WorkerLoop;
import com.echo.port.Clock;
import com.echo.port.model.JobType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.util.EnumMap;
import java.util.Map;

/** M2 装配：任务表 DAO、队列、回收器，以及（M3 起）真正干活的 WorkerLoop。 */
@Configuration
public class JobConfig {

    @Bean
    public JobDao jobDao(DataSource dataSource, EchoProperties props,
                         @Value("${spring.datasource.url:jdbc:sqlite:data/echo.db}") String url) {
        SqlitePathConfig.ensureFromUrl(url);
        return new JdbcJobDao(dataSource, props.job().leaseMs());
    }

    @Bean
    public JobReclaimer jobReclaimer(JobQueueImpl jobQueue) {
        return new JobReclaimer(jobQueue);
    }

    /**
     * Worker 默认不开：M2 阶段四个 JobType 还没有真正的处理器，
     * 开了只会把任务标成失败。M3 落地 TRANSCRIBE 处理器后再把 echo.job.worker-enabled 打开。
     */
    @Bean
    @ConditionalOnProperty(name = "echo.job.worker-enabled", havingValue = "true")
    public WorkerLoop workerLoop(JobQueueImpl jobQueue, Clock clock, EchoProperties props,
                                 ObjectProvider<JobHandler> handlerProvider,
                                 @Value("${echo.job.worker-id:worker-1}") String workerId) {
        Map<JobType, JobHandler> handlers = new EnumMap<>(JobType.class);
        handlerProvider.forEach(h -> handlers.put(h.type(), h));
        return new WorkerLoop(jobQueue, handlers, clock, workerId,
                props.job().workerCount(), props.job().pollMs(), props.job().heartbeatMs());
    }
}