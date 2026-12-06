package com.echo.app.job;

/** 指数退避：10s → 20s → 40s → 80s → 160s → 320s，每次 ±20% 抖动，避免失败任务同时重试。 */
public final class Backoff {

    private static final long BASE_MS = 10_000L;
    private static final double JITTER = 0.2d;

    private Backoff() {
    }

    public static long delayMs(int attempts) {
        return delayMs(attempts, Math.random());
    }

    /** random 取 [0,1)，测试可传固定值得到确定结果。 */
    public static long delayMs(int attempts, double random) {
        int exp = Math.max(0, attempts - 1);
        long base = BASE_MS << Math.min(exp, 10);
        double factor = 1.0d + (random * 2.0d - 1.0d) * JITTER;
        return Math.round(base * factor);
    }
}