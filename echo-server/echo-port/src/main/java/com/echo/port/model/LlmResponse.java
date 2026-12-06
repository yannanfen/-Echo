package com.echo.port.model;

/** 一次补全结果。tokens 用于 M8 计费，provider/model 用于审计与排查。 */
public record LlmResponse(
        String text,
        int promptTokens,
        int completionTokens,
        String provider,
        String model) {

    public int totalTokens() {
        return promptTokens + completionTokens;
    }
}