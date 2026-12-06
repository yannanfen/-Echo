package com.echo.app.job;

import com.echo.port.model.Job;
import com.echo.port.model.JobSpec;
import com.echo.port.model.JobStatus;
import com.echo.port.model.JobType;
import com.echo.testkit.FakeClock;
import com.echo.testkit.FakeIdGen;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 双库一致性：同一套断言在 MySQL 上再跑一遍。
 * 默认不参与 mvn test（类名以 IT 结尾）；手动执行：
 *   mvn -B test -Dtest=JobDaoMySqlIT -Decho.it.mysql.url="jdbc:mysql://127.0.0.1:3307/echo_it?user=localmind&password=localmind"
 * 连不上则整类跳过（assumption），不把本地没起 MySQL 当成失败。
 */
@Tag("mysql")
class JobDaoMySqlIT {

    private static final String DEFAULT_URL =
            "jdbc:mysql://127.0.0.1:3307/echo_it?user=localmind&password=localmind&useSSL=false&allowPublicKeyRetrieval=true";

    private static DataSource dataSource;
    private static boolean available;

    @BeforeAll
    static void prepare() {
        String url = System.getProperty("echo.it.mysql.url", DEFAULT_URL);
        DriverManagerDataSource ds = new DriverManagerDataSource(url);
        try (Connection c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new ClassPathResource("db/mysql/schema.sql"));
            dataSource = ds;
            available = true;
        } catch (Exception e) {
            System.out.println("[JobDaoMySqlIT] MySQL 不可用，跳过：" + e.getMessage());
            available = false;
        }
    }

    private JobQueueEnv env() {
        // MySQL 是持久库，用例之间必须清表，否则 FakeIdGen 的 id-1 会和上一条记录撞主键。
        new org.springframework.jdbc.core.JdbcTemplate(dataSource).execute("DELETE FROM job");
        new org.springframework.jdbc.core.JdbcTemplate(dataSource).execute("DELETE FROM dead_letter");
        FakeClock clock = new FakeClock(1_700_000_000_000L);
        JdbcJobDao dao = new JdbcJobDao(dataSource, 60_000L);
        assertThat(dao.isMysql()).isTrue();
        return new JobQueueEnv(new JobQueueImpl(dao, clock, new FakeIdGen(), 60_000L),
                new JobQueueImpl(dao, clock, new FakeIdGen(), 60_000L), clock, null);
    }

    @Test
    void selectForUpdateSkipLockedTakesEachJobOnce() {
        assumeTrue(available, "MySQL 未启动");
        JobQueueEnv e = env();
        for (int i = 0; i < 50; i++) {
            e.queue().enqueue(JobSpec.of(JobType.INDEX, "{\"i\":" + i + "}"));
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            Job job = e.queue().claim(i % 2 == 0 ? "w1" : "w2").orElseThrow();
            assertThat(seen.add(job.id())).as("任务被重复领取").isTrue();
        }
        assertThat(e.queue().claim("w1")).isEmpty();
    }

    @Test
    void retryBackoffAndDeadLetterWorkOnMysql() {
        assumeTrue(available, "MySQL 未启动");
        JobQueueEnv e = env();
        e.queue().enqueue(new JobSpec(JobType.TRANSCRIBE, "{}", null, 2, 0));
        Job job = e.queue().claim("w1").orElseThrow();
        long before = e.clock().nowMs();
        e.queue().fail(job.id(), "w1", "ASR", "第一次失败", true);
        Job stored = ((JobQueueImpl) e.queue()).dao().findById(job.id()).orElseThrow();
        assertThat(stored.nextRunAtMs() - before).isBetween(8_000L, 12_000L);

        e.clock().advance(15_000);
        Job second = e.queue().claim("w1").orElseThrow();
        e.queue().fail(second.id(), "w1", "ASR", "第二次失败", true);
        assertThat(e.queue().status(job.id())).isEqualTo(JobStatus.DEAD);
        assertThat(((JobQueueImpl) e.queue()).dao().listDeadLetters(5)).hasSize(1);
    }

    @Test
    void heartbeatExpiryReclaimsOnMysql() {
        assumeTrue(available, "MySQL 未启动");
        JobQueueEnv e = env();
        String id = e.queue().enqueue(JobSpec.of(JobType.SUMMARIZE, "{}"));
        e.queue().claim("w1");
        e.clock().advance(61_000);
        assertThat(e.queue().stillOwner(id, "w1")).isFalse();
        assertThat(e.queue().reclaimExpired()).isEqualTo(1);
        assertThat(e.queue().claim("w2")).isPresent();
    }
}