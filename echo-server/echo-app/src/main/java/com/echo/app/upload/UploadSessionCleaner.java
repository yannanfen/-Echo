package com.echo.app.upload;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Duration;

/** 每 15 分钟扫一次，删掉 24 小时没传完的会话和它们的临时目录。 */
public class UploadSessionCleaner {

    private static final Logger log = LoggerFactory.getLogger(UploadSessionCleaner.class);
    static final Duration TTL = Duration.ofHours(24);

    private final UploadServiceImpl uploadService;

    public UploadSessionCleaner(UploadServiceImpl uploadService) {
        this.uploadService = uploadService;
    }

    @Scheduled(fixedDelayString = "${echo.upload.cleanup-interval-ms:900000}",
            initialDelayString = "${echo.upload.cleanup-interval-ms:900000}")
    public void scheduledCleanup() {
        int removed = cleanup();
        if (removed > 0) {
            log.info("清理过期上传会话 {} 个", removed);
        }
    }

    /** 与定时任务分离的纯方法，测试可直接调用。 */
    public int cleanup() {
        return uploadService.cleanupExpired(TTL.toMillis());
    }
}