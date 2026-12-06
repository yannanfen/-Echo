package com.echo.common;

import com.echo.port.Clock;

/** 生产环境的时钟。测试请用 echo-testkit 的 FrozenClock，别用这个。 */
public class SystemClock implements Clock {

    public static final SystemClock INSTANCE = new SystemClock();

    @Override
    public long nowMs() {
        return System.currentTimeMillis();
    }
}