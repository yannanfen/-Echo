package com.echo.app.audit;

import com.echo.port.Clock;
import com.echo.port.IdGen;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** M8 装配：审计 DAO、异步写入器、切面、清理器、成本服务。 */
@Configuration
public class AuditConfig {

    @Bean
    public AuditSanitizer auditSanitizer() {
        return new AuditSanitizer();
    }

    @Bean
    public JdbcAuditDao auditDao(JdbcTemplate jdbc) {
        upgradeAuditLog(jdbc);
        return new JdbcAuditDao(jdbc);
    }

    /**
     * 老开发库的 audit_log 没有 ok / error 列（schema.sql 是 IF NOT EXISTS，不会补列）。
     * 这里做一次幂等升级：重复执行时数据库报"列已存在"，忽略即可。
     * 没有引 Flyway 的原因是当初为了离线仓库省依赖（见 dev-log D-004），
     * 单机小工具用这种"启动即自愈"的方式够了。
     */
    static void upgradeAuditLog(JdbcTemplate jdbc) {
        addColumnIfMissing(jdbc, "ALTER TABLE audit_log ADD COLUMN ok INTEGER NOT NULL DEFAULT 1");
        addColumnIfMissing(jdbc, "ALTER TABLE audit_log ADD COLUMN error TEXT");
    }

    private static void addColumnIfMissing(JdbcTemplate jdbc, String ddl) {
        try {
            jdbc.execute(ddl);
        } catch (RuntimeException ignored) {
            // 列已存在：正常情况
        }
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    @ConditionalOnMissingBean(AuditWriter.class)
    public AuditWriter auditWriter(JdbcAuditDao dao) {
        return new AuditWriter(dao);
    }

    @Bean
    public AuditAspect auditAspect(AuditWriter writer, IdGen idGen, Clock clock, AuditSanitizer sanitizer) {
        return new AuditAspect(writer, idGen, clock, sanitizer);
    }

    @Bean
    public AuditSink auditSink(AuditWriter writer, IdGen idGen, Clock clock, AuditSanitizer sanitizer) {
        return new AuditSink(writer, idGen, clock, sanitizer);
    }

    @Bean
    public AuditCleaner auditCleaner(JdbcAuditDao dao, Clock clock) {
        return new AuditCleaner(dao, clock);
    }

    @Bean
    public CostService costService(JdbcAuditDao dao, Clock clock) {
        return new CostService(dao, clock);
    }
}
