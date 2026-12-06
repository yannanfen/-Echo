package com.echo.app.audit;

import com.echo.port.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** 审计保留期：默认留 90 天，每天凌晨 3 点清一次。 */
public class AuditCleaner {

    private static final Logger log = LoggerFactory.getLogger(AuditCleaner.class);

    static final long RETENTION_MS = 90L * 24 * 3600 * 1000;

    private final JdbcAuditDao dao;
    private final Clock clock;

    public AuditCleaner(JdbcAuditDao dao, Clock clock) {
        this.dao = dao;
        this.clock = clock;
    }

    @Scheduled(cron = "${echo.audit.clean-cron:0 0 3 * * *}")
    public void clean() {
        int removed = cleanupNow();
        if (removed > 0) {
            log.info("审计清理：删除 {} 条早于 90 天的记录", removed);
        }
    }

    public int cleanupNow() {
        return dao.deleteBefore(clock.nowMs() - RETENTION_MS);
    }
}
