package com.echo.app.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 熔断状态机：闭 → 开 → 半开（只放一个探针）→ 闭 / 再开。 */
class CircuitBreakerTest {

    private static final long T0 = 1_766_000_000_000L;

    @Test
    void opensAfterThresholdAndBlocksCalls() {
        CircuitBreaker breaker = new CircuitBreaker(5, 30_000);
        for (int i = 0; i < 5; i++) {
            breaker.recordFailure(T0);
        }
        assertThat(breaker.state(T0)).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker.allow(T0)).isFalse();
    }

    @Test
    void halfOpenAllowsExactlyOneProbe() {
        CircuitBreaker breaker = new CircuitBreaker(5, 30_000);
        for (int i = 0; i < 5; i++) {
            breaker.recordFailure(T0);
        }
        long t1 = T0 + 30_000;
        assertThat(breaker.state(t1)).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertThat(breaker.allow(t1)).isTrue();
        assertThat(breaker.allow(t1)).isFalse();
    }

    @Test
    void probeSuccessClosesProbeFailureReopens() {
        CircuitBreaker breaker = new CircuitBreaker(5, 30_000);
        for (int i = 0; i < 5; i++) {
            breaker.recordFailure(T0);
        }
        long t1 = T0 + 30_000;
        breaker.allow(t1);
        breaker.recordSuccess();
        assertThat(breaker.state(t1)).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.allow(t1)).isTrue();

        for (int i = 0; i < 5; i++) {
            breaker.recordFailure(t1);
        }
        long t2 = t1 + 30_000;
        breaker.allow(t2);
        breaker.recordFailure(t2);
        assertThat(breaker.state(t2 + 1)).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker.state(t2 + 30_000)).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    }

    @Test
    void failureStreakIsCountedOnlyConsecutively() {
        CircuitBreaker breaker = new CircuitBreaker(5, 30_000);
        for (int i = 0; i < 4; i++) {
            breaker.recordFailure(T0);
        }
        breaker.recordSuccess();
        for (int i = 0; i < 4; i++) {
            breaker.recordFailure(T0);
        }
        assertThat(breaker.state(T0)).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.consecutiveFailures()).isEqualTo(4);
    }
}
