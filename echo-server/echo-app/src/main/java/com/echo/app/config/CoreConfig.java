package com.echo.app.config;

import com.echo.app.infra.FileBlobStore;
import com.echo.app.infra.InMemoryJobQueue;
import com.echo.app.upload.JdbcMediaAssetDao;
import com.echo.app.upload.JdbcUploadSessionDao;
import com.echo.app.upload.MediaAssetDao;
import com.echo.app.upload.UploadServiceImpl;
import com.echo.app.upload.UploadSessionCleaner;
import com.echo.app.upload.UploadSessionDao;
import com.echo.common.SnowflakeIdGen;
import com.echo.common.SystemClock;
import com.echo.port.BlobStore;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.upload.UploadApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/**
 * 装配层：端口 → 实现。M2 会用 JdbcJobQueue 覆盖这里的 InMemoryJobQueue
 * （@ConditionalOnMissingBean 让后到的实现自动生效，不用改 M1 代码）。
 */
@Configuration
@EnableScheduling
public class CoreConfig {

    @Bean
    public Clock clock() {
        return new SystemClock();
    }

    @Bean
    public IdGen idGen(Clock clock) {
        return new SnowflakeIdGen(clock, 1L, 1L);
    }

    @Bean
    public BlobStore blobStore(EchoProperties props) {
        try {
            return new FileBlobStore(Path.of(props.storage().root()));
        } catch (IOException e) {
            throw new UncheckedIOException("初始化 BlobStore 失败", e);
        }
    }

    @Bean
    @ConditionalOnMissingBean(JobQueue.class)
    public JobQueue jobQueue(Clock clock, IdGen idGen) {
        return new InMemoryJobQueue(clock, idGen);
    }

    @Bean
    public MediaAssetDao mediaAssetDao(DataSource dataSource) {
        return new JdbcMediaAssetDao(dataSource);
    }

    @Bean
    public UploadSessionDao uploadSessionDao(DataSource dataSource) {
        return new JdbcUploadSessionDao(dataSource);
    }

    @Bean
    public UploadServiceImpl uploadService(MediaAssetDao mediaAssetDao, UploadSessionDao uploadSessionDao,
                                          BlobStore blobStore, JobQueue jobQueue, Clock clock, IdGen idGen,
                                          EchoProperties props) {
        return new UploadServiceImpl(mediaAssetDao, uploadSessionDao, blobStore, jobQueue, clock, idGen,
                Path.of(props.storage().root()).resolveSibling("upload"),
                (int) props.upload().chunkSize(), props.upload().maxSize());
    }

    @Bean
    public UploadApi uploadApi(UploadServiceImpl uploadService) {
        return uploadService;
    }

    @Bean
    public UploadSessionCleaner uploadSessionCleaner(UploadServiceImpl uploadService) {
        return new UploadSessionCleaner(uploadService);
    }
}