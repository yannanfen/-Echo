package com.echo.app.model;

/**
 * 一次模型调用的计量事件。M7 发，M8 收（异步落 audit_log），设置页也拿它算"最近延迟"。
 */
public record ModelCallEvent(
        String provider,
        String model,
        Provider.Kind kind,
        int inTokens,
        int outTokens,
        long latencyMs,
        double costCny,
        boolean ok,
        String error) {

    @FunctionalInterface
    public interface Sink {
        void accept(ModelCallEvent event);
    }
}
