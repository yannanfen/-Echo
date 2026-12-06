package com.echo.testkit;

import com.echo.port.IdGen;

import java.util.concurrent.atomic.AtomicLong;

/** 自增 ID，测试里可预期：id-1、id-2 …… */
public class FakeIdGen implements IdGen {

    private final AtomicLong seq = new AtomicLong();

    @Override
    public String nextId() {
        return "id-" + seq.incrementAndGet();
    }
}