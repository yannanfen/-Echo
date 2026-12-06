package com.echo.testkit;

import com.echo.port.LlmPort;
import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 按队列返回预设输出；队空时返回 fallback（默认是一段纯文本）。
 * 可以记录收到的所有请求，用于断言 prompt 里包含某个片段。
 */
public class FakeLlmPort implements LlmPort {

    private final Deque<String> responses = new ArrayDeque<>();
    private final List<LlmRequest> requests = new ArrayList<>();
    private String fallback = "{}";

    public FakeLlmPort push(String response) {
        responses.addLast(response);
        return this;
    }

    public FakeLlmPort fallback(String fallback) {
        this.fallback = fallback;
        return this;
    }

    public List<LlmRequest> requests() {
        return List.copyOf(requests);
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        requests.add(request);
        String text = responses.isEmpty() ? fallback : responses.removeFirst();
        return new LlmResponse(text, 10, 20, "fake", "fake-model");
    }
}