package com.echo.port.model;

/** 一次补全请求。json=true 时要求模型返回 JSON（配合 response_format）。 */
public record LlmRequest(String prompt, int maxTokens, double temperature, boolean json) {

    public static LlmRequest json(String prompt) {
        return new LlmRequest(prompt, 2048, 0.2, true);
    }

    public static LlmRequest text(String prompt) {
        return new LlmRequest(prompt, 1024, 0.3, false);
    }
}