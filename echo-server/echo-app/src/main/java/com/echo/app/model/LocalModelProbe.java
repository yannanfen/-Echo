package com.echo.app.model;

import com.echo.port.Clock;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 本地模型的连通性探测：每 30 秒打一次本地提供方（Ollama / worker），
 * 连续 3 次成功才算"回来了"——避免网络抖动导致来回切。
 */
public class LocalModelProbe {

    public record Status(boolean ok, long latencyMs, long checkedAtMs, int consecutiveOk) {
    }

    static final int RECOVER_THRESHOLD = 3;

    private final ProviderRegistry registry;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private final Map<String, Status> statuses = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> successes = new ConcurrentHashMap<>();

    public LocalModelProbe(ProviderRegistry registry, Clock clock) {
        this.registry = registry;
        this.clock = clock;
    }

    /** 定时探测入口（装配在 ModelConfig）。 */
    @org.springframework.scheduling.annotation.Scheduled(
            fixedDelayString = "${echo.model.probe-interval-ms:30000}", initialDelayString = "5000")
    public Map<String, Status> probeAll() {
        List<Provider> locals = registry.all().stream()
                .filter(p -> p.privacy() == Provider.Privacy.LOCAL && p.enabled())
                .toList();
        Map<String, Status> out = new LinkedHashMap<>();
        for (Provider p : locals) {
            out.put(p.name(), probe(p));
        }
        return out;
    }

    public Status probe(Provider provider) {
        long start = clock.nowMs();
        boolean ok = ping(provider.baseUrl());
        long latency = clock.nowMs() - start;
        AtomicInteger counter = successes.computeIfAbsent(provider.name(), k -> new AtomicInteger());
        int consecutive = ok ? counter.incrementAndGet() : counter.getAndSet(0);
        Status status = new Status(ok, latency, clock.nowMs(), consecutive);
        statuses.put(provider.name(), status);
        return status;
    }

    public Map<String, Status> statuses() {
        return Map.copyOf(statuses);
    }

    /** 本地是否真的可用：只有连续成功达到阈值才算恢复。 */
    public boolean localRecovered(String providerName) {
        Status status = statuses.get(providerName);
        return status != null && status.ok() && status.consecutiveOk() >= RECOVER_THRESHOLD;
    }

    private boolean ping(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return false;
        }
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/models"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() / 100 == 2;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
