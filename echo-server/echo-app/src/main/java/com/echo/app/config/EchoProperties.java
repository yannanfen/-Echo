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
        Model model) {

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
}