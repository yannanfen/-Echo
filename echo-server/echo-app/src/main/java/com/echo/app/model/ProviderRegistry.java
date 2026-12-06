package com.echo.app.model;

import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * provider_config 表的读入口 + 内存缓存。
 *
 * 启动时把 echо.llm.* 的配置写成一行 provider，之后一律从表里读：
 * 这样"改配置"就变成了改表 + reload，不需要重启进程。
 */
public class ProviderRegistry {

    private final JdbcTemplate jdbc;
    private final Environment environment;
    private volatile List<Provider> cache = List.of();

    public ProviderRegistry(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
        reload();
    }

    /** 从表里重新加载；默认按 priority 从小到大。 */
    public synchronized void reload() {
        List<Provider> loaded = new ArrayList<>();
        jdbc.query("SELECT name, kind, base_url, api_key_ref, model, priority, cost_in, cost_out, enabled "
                        + "FROM provider_config ORDER BY priority ASC, name ASC",
                rs -> {
                    loaded.add(new Provider(
                            rs.getString("name"),
                            Provider.Kind.valueOf(rs.getString("kind").toUpperCase(Locale.ROOT)),
                            rs.getString("base_url"),
                            rs.getString("api_key_ref"),
                            rs.getString("model"),
                            rs.getInt("priority"),
                            rs.getDouble("cost_in"),
                            rs.getDouble("cost_out"),
                            rs.getInt("enabled") != 0));
                });
        cache = List.copyOf(loaded);
    }

    public List<Provider> all() {
        return cache;
    }

    public List<Provider> enabled(Provider.Kind kind) {
        return cache.stream()
                .filter(p -> p.enabled() && p.kind() == kind)
                .sorted(Comparator.comparingInt(Provider::priority).thenComparing(Provider::name))
                .toList();
    }

    /** 整体替换（设置页保存时用）。 */
    public synchronized void replaceAll(List<Provider> providers) {
        jdbc.update("DELETE FROM provider_config");
        for (Provider p : providers) {
            jdbc.update("INSERT INTO provider_config (name, kind, base_url, api_key_ref, model, priority, cost_in, cost_out, enabled) "
                            + "VALUES (?,?,?,?,?,?,?,?,?)",
                    p.name(), p.kind().name(), p.baseUrl(), p.apiKeyRef(), p.model(),
                    p.priority(), p.costIn(), p.costOut(), p.enabled() ? 1 : 0);
        }
        reload();
    }

    /** api_key_ref 里存的是环境变量名，真正的 Key 不进数据库。 */
    public String apiKey(Provider p) {
        if (p.apiKeyRef() == null || p.apiKeyRef().isBlank()) {
            return "";
        }
        String value = environment.getProperty(p.apiKeyRef());
        return value == null ? System.getenv(p.apiKeyRef()) : value;
    }

    /** 表是空的就按 echo.llm.* 播一条种子，避免首次启动没有任何可调用方。 */
    public void seedIfEmpty(String baseUrl, String apiKeyRef, String model) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM provider_config", Integer.class);
        if (count != null && count > 0) {
            return;
        }
        replaceAll(List.of(new Provider("deepseek", Provider.Kind.LLM, baseUrl, apiKeyRef, model,
                10, 0.002, 0.008, true)));
    }
}
