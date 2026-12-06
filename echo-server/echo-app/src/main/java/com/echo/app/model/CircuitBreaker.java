package com.echo.app.model;

/**
 * 每个提供方一个熔断器：连续 5 次失败进入 OPEN，30 秒后进入 HALF_OPEN 只放一个探针，
 * 探针成功回 CLOSED，失败重新计时。
 *
 * 只记"连续失败"而不是失败率：单机单用户场景下请求本来就稀疏，
 * 用失败率会因为没有流量而永远不触发。
 */
public class CircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    static final int THRESHOLD = 5;
    static final long OPEN_MS = 30_000;

    private final long openMs;
    private final int threshold;

    private int consecutiveFailures;
    private long openedAtMs = -1;
    private boolean halfOpenProbeTaken;

    public CircuitBreaker() {
        this(THRESHOLD, OPEN_MS);
    }

    public CircuitBreaker(int threshold, long openMs) {
        this.threshold = threshold;
        this.openMs = openMs;
    }

    public synchronized State state(long nowMs) {
        if (openedAtMs < 0) {
            return State.CLOSED;
        }
        if (nowMs - openedAtMs >= openMs) {
            return State.HALF_OPEN;
        }
        return State.OPEN;
    }

    /** 是否允许这次调用；HALF_OPEN 期间只放行一个探针。 */
    public synchronized boolean allow(long nowMs) {
        State state = state(nowMs);
        if (state == State.CLOSED) {
            return true;
        }
        if (state == State.OPEN) {
            return false;
        }
        if (halfOpenProbeTaken) {
            return false;
        }
        halfOpenProbeTaken = true;
        return true;
    }

    public synchronized void recordSuccess() {
        consecutiveFailures = 0;
        openedAtMs = -1;
        halfOpenProbeTaken = false;
    }

    public synchronized void recordFailure(long nowMs) {
        consecutiveFailures++;
        if (state(nowMs) == State.HALF_OPEN) {
            // 探针失败：重新等一个周期
            openedAtMs = nowMs;
            halfOpenProbeTaken = false;
            return;
        }
        if (consecutiveFailures >= threshold) {
            openedAtMs = nowMs;
            halfOpenProbeTaken = false;
        }
    }

    public synchronized int consecutiveFailures() {
        return consecutiveFailures;
    }

    /** 手动复位（设置页的"重置熔断"用）。 */
    public synchronized void reset() {
        consecutiveFailures = 0;
        openedAtMs = -1;
        halfOpenProbeTaken = false;
    }
}
