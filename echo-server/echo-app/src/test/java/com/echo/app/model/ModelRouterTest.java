package com.echo.app.model;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.LlmPort;
import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.mock.env.MockEnvironment;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 路由的五种情形：云端挂、可重试、熔断开、预算满、全挂。 */
class ModelRouterTest {

    @TempDir
    Path dir;

    private JdbcTemplate jdbc;
    private ProviderRegistry registry;
    private ModelRouter router;
    private final Map<String, Deque<Object>> script = new HashMap<>();
    private final AtomicLong now = new AtomicLong(1_766_000_000_000L);

    @BeforeEach
    void setUp() throws Exception {
        SQLiteConfig config = new SQLiteConfig();
        SQLiteDataSource ds = new SQLiteDataSource(config);
        ds.setUrl("jdbc:sqlite:" + dir.resolve("router.db").toAbsolutePath());
        Connection connection = DataSourceUtils.getConnection(ds);
        try {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/sqlite/schema.sql"));
        } finally {
            DataSourceUtils.releaseConnection(connection, ds);
        }
        jdbc = new JdbcTemplate(ds);
        registry = new ProviderRegistry(jdbc, new MockEnvironment());
        registry.replaceAll(List.of(
                new Provider("cloud", Provider.Kind.LLM, "https://api.deepseek.com", "", "deepseek-chat",
                        10, 0.002, 0.008, true),
                new Provider("local", Provider.Kind.LLM, "http://127.0.0.1:11434/v1", "", "qwen2.5:7b",
                        100, 0.0, 0.0, true)));
        BudgetGuard budget = new BudgetGuard(jdbc, 1.0);
        router = new ModelRouter(registry, this::scripted, budget, now::get,
                ModelRouter.PrivacyPolicy.PREFER_LOCAL);
    }

    private LlmPort scripted(Provider provider, String apiKey) {
        Deque<Object> queue = script.computeIfAbsent(provider.name(), k -> new ArrayDeque<>());
        return request -> {
            Object next = queue.poll();
            if (next instanceof RuntimeException error) {
                throw error;
            }
            if (next instanceof LlmResponse response) {
                return response;
            }
            throw new BusinessException(ErrorCode.NO_PROVIDER, "脚本没安排 " + provider.name());
        };
    }

    private Deque<Object> scriptFor(String name) {
        return script.computeIfAbsent(name, k -> new ArrayDeque<>());
    }

    private static LlmResponse ok(String text, int in, int out) {
        return new LlmResponse(text, in, out, "test", "m");
    }

    /** 云端 5xx → 本地直接兜住，且记在预算里。 */
    @Test
    void cloudFailureFallsBackToLocal() {
        scriptFor("cloud").add(new BusinessException(ErrorCode.LLM_UNAVAILABLE, "502", false));
        scriptFor("local");
        scriptFor("local").add(ok("本地回答", 3, 5));

        LlmResponse response = router.complete(new LlmRequest("总结", 100, 0.2, false));

        assertThat(response.text()).isEqualTo("本地回答");
        assertThat(response.provider()).isEqualTo("test");
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(cost),0) FROM cost_daily WHERE kind='CLOUD'",
                Double.class)).isZero();
    }

    /** 云端超时可重试：第一次失败、第二次成功，不该切走。 */
    @Test
    void retryableFailureRetriedOnSameProvider() {
        scriptFor("cloud").add(new BusinessException(ErrorCode.LLM_TIMEOUT, "超时", true));
        scriptFor("cloud").add(ok("重试后成功", 4, 4));

        LlmResponse response = router.complete(new LlmRequest("总结", 100, 0.2, false));

        assertThat(response.text()).isEqualTo("重试后成功");
        assertThat(script.get("cloud")).isEmpty();
    }

    /** 连续失败把熔断打开，后续请求不再浪费在云端。 */
    @Test
    void breakerOpensAndSkipsCloud() {
        scriptFor("cloud").add(new BusinessException(ErrorCode.LLM_UNAVAILABLE, "502", false));
        for (int i = 0; i < CircuitBreaker.THRESHOLD; i++) {
            try {
                router.complete(new LlmRequest("x", 10, 0.0, false));
            } catch (BusinessException ignored) {
                // 前几次没有本地可用，预期失败
            }
        }
        assertThat(router.breaker("cloud").state(now.get())).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(router.candidates()).extracting(Provider::name).containsExactly("local");
    }

    /** 日预算用尽后只允许本地。 */
    @Test
    void budgetExhaustedBlocksCloud() {
        jdbc.update("INSERT INTO cost_daily (day, kind, cost, calls) VALUES (?, 'CLOUD', 2.0, 1)",
                java.time.LocalDate.now().toString());
        assertThat(router.candidates()).extracting(Provider::name).containsExactly("local");

        // 本地也挂 → 抛出的是"没有可用"而不是超预算（本地仍在名单里，但脚本没安排）
        scriptFor("local");
        assertThatThrownBy(() -> router.complete(new LlmRequest("x", 10, 0.0, false)))
                .isInstanceOf(BusinessException.class);
    }

    /** 预算为 0（= 完全禁止云端）且没有本地 → BUDGET_EXCEEDED，提示要换成本地模型。 */
    @Test
    void zeroBudgetWithNoLocalFailsClearly() {
        registry.replaceAll(List.of(new Provider("cloud", Provider.Kind.LLM, "https://api.deepseek.com", "",
                "deepseek-chat", 10, 0.002, 0.008, true)));
        BudgetGuard zero = new BudgetGuard(jdbc, 0);
        ModelRouter strict = new ModelRouter(registry, this::scripted, zero, now::get,
                ModelRouter.PrivacyPolicy.STRICT);

        assertThatThrownBy(() -> strict.complete(new LlmRequest("x", 10, 0.0, false)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode())
                .isEqualTo(ErrorCode.BUDGET_EXCEEDED);
    }

    /** 成功调用会记账，并计入当天花费。 */
    @Test
    void successRecordsCost() {
        scriptFor("cloud").add(ok("回答", 1000, 1000));

        router.complete(new LlmRequest("x", 10, 0.0, false));

        double spent = new BudgetGuard(jdbc, 1.0).spentTodayCny();
        assertThat(spent).isGreaterThan(0.0);
    }
}
