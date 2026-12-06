package com.echo.port;

/**
 * 时间端口。全项目禁止直接调用 System.currentTimeMillis()，一律走这个接口，
 * 这样测试里可以用 FrozenClock 把时间拨快，验证"超时回收""预算清零"这类逻辑。
 */
public interface Clock {
    long nowMs();
}