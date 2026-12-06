package com.echo.common;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnowflakeIdGenTest {

    @Test
    void generatesUniqueIdsAcrossTenThreads() throws Exception {
        SnowflakeIdGen gen = new SnowflakeIdGen(SystemClock.INSTANCE, 1, 1);
        int threads = 10;
        int perThread = 2_000;
        Set<String> ids = ConcurrentHashMap.newKeySet();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                start.await();
                for (int i = 0; i < perThread; i++) {
                    ids.add(gen.nextId());
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS), "线程池未在 30 秒内结束");
        assertEquals(threads * perThread, ids.size(), "出现了重复 ID");
    }

    @Test
    void rejectsOutOfRangeWorkerId() {
        try {
            new SnowflakeIdGen(SystemClock.INSTANCE, 32, 1);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("workerId=32 应当被拒绝");
    }
}