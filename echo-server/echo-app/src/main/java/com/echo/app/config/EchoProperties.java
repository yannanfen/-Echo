package com.echo.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 全部可调参数集中在 application.yml 的 echo.* 下，代码里不写魔法数字。 */
@ConfigurationProperties(prefix = "echo")
public record EchoProperties(
        Db db,
        Storage storage,
        Upload upload,
        Job job,
        Archive archive,
        Model model,
        Asr asr) {

    public record Db(String flavor) {
    }

    public record Storage(String root) {
    }

    public record Upload(long chunkSize, long maxSize) {
    }

    public record Job(long leaseMs, long heartbeatMs, long pollMs, int workerCount) {
    }

    public record Archive(String root) {
    }

    public record Model(double dailyBudgetCny) {
    }

    /** 转写相关：ffmpeg 路径、Python worker 地址与切段参数。 */
    public record Asr(
            String ffmpeg,
            String ffprobe,
            String workerUrl,
            long requestTimeoutMs,
            long segmentTargetMs,
            long segmentMinMs,
            long segmentMaxMs,
            long overlapMs,
            String model) {
    }
}