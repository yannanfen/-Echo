package com.echo.web.api;

import com.echo.app.model.BudgetGuard;
import com.echo.app.model.LocalModelProbe;
import com.echo.app.model.ModelRouter;
import com.echo.app.model.Provider;
import com.echo.app.model.ProviderRegistry;
import com.echo.common.ApiResponse;
import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.Clock;
import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 设置：模型提供方列表、预算、可用状态、改配置、单点测试。 */
@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final ProviderRegistry registry;
    private final ModelRouter router;
    private final BudgetGuard budget;
    private final LocalModelProbe probe;
    private final Clock clock;

    public SettingsController(ProviderRegistry registry, ModelRouter router, BudgetGuard budget,
                              LocalModelProbe probe, Clock clock) {
        this.registry = registry;
        this.router = router;
        this.budget = budget;
        this.probe = probe;
        this.clock = clock;
    }

    public record ProviderView(String name, String kind, String baseUrl, String apiKeyRef, String model,
                               int priority, double costIn, double costOut, boolean enabled,
                               String privacy, String state, boolean available) {
    }

    public record ModelsView(List<ProviderView> providers, List<String> order, BudgetView budget) {
    }

    public record BudgetView(double dailyCny, double spentTodayCny, boolean cloudAllowed) {
    }

    @GetMapping("/models")
    public ApiResponse<ModelsView> models() {
        long now = clock.nowMs();
        List<String> order = router.candidates().stream().map(Provider::name).toList();
        Map<String, LocalModelProbe.Status> statuses = probe.statuses();
        List<ProviderView> views = new ArrayList<>();
        for (Provider p : registry.all()) {
            LocalModelProbe.Status status = statuses.get(p.name());
            views.add(new ProviderView(p.name(), p.kind().name(), p.baseUrl(), p.apiKeyRef(), p.model(),
                    p.priority(), p.costIn(), p.costOut(), p.enabled(),
                    p.privacy().name(), router.breaker(p.name()).state(now).name(),
                    status != null && status.ok()));
        }
        return ApiResponse.ok(new ModelsView(views, order,
                new BudgetView(budget.dailyLimitCny(), budget.spentTodayCny(), budget.cloudAllowed())));
    }

    /** 真实打一次 ping，比只看配置更可信。 */
    @GetMapping("/models/status")
    public ApiResponse<Map<String, Map<String, Object>>> status() {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Provider p : registry.all()) {
            Map<String, Object> row = new LinkedHashMap<>();
            long start = clock.nowMs();
            boolean ok;
            String error = null;
            try {
                LlmResponse response = router.call(p.name(), new LlmRequest("回复 ok", 8, 0.0, false));
                ok = response.text() != null;
            } catch (BusinessException e) {
                ok = false;
                error = e.getMessage();
            }
            row.put("ok", ok);
            row.put("latencyMs", clock.nowMs() - start);
            row.put("provider", p.name());
            if (error != null) {
                row.put("error", error);
            }
            out.put(p.name(), row);
        }
        return ApiResponse.ok(out);
    }

    public record ProviderRequest(String name, String kind, String baseUrl, String apiKeyRef, String model,
                                  Integer priority, Double costIn, Double costOut, Boolean enabled) {
    }

    @PutMapping("/models")
    public ApiResponse<ModelsView> save(@RequestBody List<ProviderRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "至少保留一个提供方");
        }
        List<Provider> providers = new ArrayList<>();
        for (ProviderRequest r : requests) {
            if (r.name() == null || r.name().isBlank()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "提供方名称不能为空");
            }
            providers.add(new Provider(r.name().trim(),
                    Provider.Kind.valueOf(r.kind() == null ? "LLM" : r.kind().toUpperCase()),
                    r.baseUrl(), r.apiKeyRef(), r.model(),
                    r.priority() == null ? 50 : r.priority(),
                    r.costIn() == null ? 0.0 : r.costIn(),
                    r.costOut() == null ? 0.0 : r.costOut(),
                    r.enabled() == null || r.enabled()));
        }
        registry.replaceAll(providers);
        return models();
    }

    @PostMapping("/models/{name}/test")
    public ApiResponse<Map<String, Object>> test(@PathVariable String name) {
        Map<String, Object> out = new LinkedHashMap<>();
        long start = clock.nowMs();
        LlmResponse response = router.call(name, new LlmRequest("用一句话说明你是什么模型", 32, 0.0, false));
        out.put("ok", true);
        out.put("latencyMs", clock.nowMs() - start);
        out.put("text", response.text());
        out.put("provider", response.provider());
        return ApiResponse.ok(out);
    }

    /** 给压测/演示用：把熔断全部复位。 */
    @PostMapping("/models/reset-breakers")
    public ApiResponse<Map<String, String>> resetBreakers() {
        for (Provider p : registry.all()) {
            router.breaker(p.name()).reset();
        }
        return ApiResponse.ok(Map.of("reset", "ok"));
    }
}
