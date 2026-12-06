package com.echo.app.model;

import com.echo.app.llm.OpenAiLlmPort;
import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.Clock;
import com.echo.port.LlmPort;
import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 模型路由：把"调用一个大模型"变成"调用一个可治理的模型池"。
 *
 * 顺序：隐私（STRICT 时只留本地）→ 预算（超了就只剩本地）→ 熔断（打开的跳过）
 * → 成本 → 优先级。任何一层都不符合就换下一个，全都不行才报错。
 *
 * 这里是 LlmPort 的唯一实现，笔记和问答都走它，所以"用了哪个模型"只在一个地方决定。
 */
public class ModelRouter implements LlmPort {

    public enum PrivacyPolicy { STRICT, PREFER_LOCAL, ANY }

    @FunctionalInterface
    public interface LlmFactory {
        LlmPort create(Provider provider, String apiKey);
    }

    private final ProviderRegistry registry;
    private final LlmFactory factory;
    private final BudgetGuard budget;
    private final Clock clock;
    private final PrivacyPolicy policy;
    private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();
    private final List<ModelCallEvent.Sink> sinks = new CopyOnWriteArrayList<>();

    public ModelRouter(ProviderRegistry registry, LlmFactory factory, BudgetGuard budget,
                       Clock clock, PrivacyPolicy policy) {
        this.registry = registry;
        this.factory = factory;
        this.budget = budget;
        this.clock = clock;
        this.policy = policy;
    }

    public static LlmFactory openAiCompatible(Duration timeout) {
        return (p, apiKey) -> new OpenAiLlmPort(p.baseUrl(), apiKey, p.model(), timeout);
    }

    public void addSink(ModelCallEvent.Sink sink) {
        sinks.add(sink);
    }

    public CircuitBreaker breaker(String providerName) {
        return breakers.computeIfAbsent(providerName, k -> new CircuitBreaker());
    }

    /** 当前可用顺序，设置页要展示"现在会选谁"。 */
    public List<Provider> candidates() {
        List<Provider> all = new ArrayList<>(registry.enabled(Provider.Kind.LLM));
        boolean cloudOk = budget.cloudAllowed();
        all.removeIf(p -> p.cloud()
                && (policy == PrivacyPolicy.STRICT || !cloudOk || !breaker(p.name()).allow(clock.nowMs())));
        all.sort(Comparator
                .comparingInt((Provider p) -> policy == PrivacyPolicy.PREFER_LOCAL && !p.cloud() ? 0 : 1)
                .thenComparingDouble(Provider::costIn)
                .thenComparingInt(Provider::priority));
        return all;
    }

    /** 指定提供方直接调用（设置页"测试连通"用），绕过排序但仍记账与熔断。 */
    public LlmResponse call(String providerName, LlmRequest request) {
        Provider provider = registry.all().stream()
                .filter(p -> p.name().equals(providerName))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST, "没有这个提供方：" + providerName));
        long start = clock.nowMs();
        try {
            LlmResponse response = factory.create(provider, registry.apiKey(provider)).complete(request);
            breaker(provider.name()).recordSuccess();
            double cost = costOf(provider, response);
            if (provider.cloud()) {
                budget.recordCloudCall(cost);
            }
            emit(new ModelCallEvent(provider.name(), provider.model(), provider.kind(),
                    response.promptTokens(), response.completionTokens(),
                    clock.nowMs() - start, cost, true, null));
            return response;
        } catch (BusinessException e) {
            breaker(provider.name()).recordFailure(clock.nowMs());
            emit(new ModelCallEvent(provider.name(), provider.model(), provider.kind(),
                    0, 0, clock.nowMs() - start, 0, false, e.getMessage()));
            throw e;
        }
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        List<Provider> candidates = candidates();
        if (candidates.isEmpty()) {
            if (!budget.cloudAllowed() && !registry.enabled(Provider.Kind.LLM).isEmpty()) {
                throw new BusinessException(ErrorCode.BUDGET_EXCEEDED, "今日云端预算已用完，且没有可用的本地模型");
            }
            throw new BusinessException(ErrorCode.NO_PROVIDER, "没有可用的模型提供方");
        }
        ErrorCode lastError = null;
        String lastMessage = null;
        for (Provider provider : candidates) {
            for (int attempt = 0; attempt < 2; attempt++) {
                long start = clock.nowMs();
                try {
                    LlmResponse response = factory.create(provider, registry.apiKey(provider)).complete(request);
                    breaker(provider.name()).recordSuccess();
                    double cost = costOf(provider, response);
                    if (provider.cloud()) {
                        budget.recordCloudCall(cost);
                    }
                    emit(new ModelCallEvent(provider.name(), provider.model(), provider.kind(),
                            response.promptTokens(), response.completionTokens(),
                            clock.nowMs() - start, cost, true, null));
                    return response;
                } catch (BusinessException e) {
                    long latency = clock.nowMs() - start;
                    breaker(provider.name()).recordFailure(clock.nowMs());
                    emit(new ModelCallEvent(provider.name(), provider.model(), provider.kind(),
                            0, 0, latency, 0, false, e.getMessage()));
                    lastError = e.errorCode();
                    lastMessage = e.getMessage();
                    if (!retryable(e) || attempt == 1) {
                        break;
                    }
                    sleep(150 + ThreadLocalRandom.current().nextInt(150));
                }
            }
        }
        throw new BusinessException(lastError == null ? ErrorCode.NO_PROVIDER : lastError,
                lastMessage == null ? "所有模型提供方都不可用" : lastMessage, true);
    }

    private static boolean retryable(BusinessException e) {
        return e.retryable()
                && (e.errorCode() == ErrorCode.LLM_UNAVAILABLE || e.errorCode() == ErrorCode.LLM_TIMEOUT);
    }

    private static double costOf(Provider p, LlmResponse r) {
        return (r.promptTokens() / 1000.0) * p.costIn() + (r.completionTokens() / 1000.0) * p.costOut();
    }

    private void emit(ModelCallEvent event) {
        for (ModelCallEvent.Sink sink : sinks) {
            try {
                sink.accept(event);
            } catch (RuntimeException ignored) {
                // 计量失败不能影响主流程
            }
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
