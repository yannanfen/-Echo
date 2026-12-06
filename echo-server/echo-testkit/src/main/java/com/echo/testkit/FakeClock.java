package com.echo.testkit;

import com.echo.port.Clock;

/** 可拨动的时钟：测试里 advance(1000) 就前进 1 秒，不必真的 sleep。 */
public class FakeClock implements Clock {

    private volatile long nowMs;

    public FakeClock(long startMs) {
        this.nowMs = startMs;
    }

    @Override
    public long nowMs() {
        return nowMs;
    }

    public void advance(long deltaMs) {
        nowMs += deltaMs;
    }

    public void set(long epochMs) {
        nowMs = epochMs;
    }
}