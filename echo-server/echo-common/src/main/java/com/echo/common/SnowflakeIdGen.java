package com.echo.common;

import com.echo.port.IdGen;
import com.echo.port.Clock;

/**
 * 雪花算法：41 位时间戳（毫秒）+ 5 位机房 + 5 位机器 + 12 位序列。
 * 单机单实例够用；多实例部署时必须给不同的 workerId，否则会撞号。
 *
 * 时间回拨处理：只等待不抛错，最多等 5ms——本项目的 ID 不需要强单调。
 */
public class SnowflakeIdGen implements IdGen {

    /** 2026-01-01 00:00:00 UTC+8，项目开始时间，让 ID 更短。 */
    private static final long EPOCH_MS = 1767196800000L;
    private static final long WORKER_BITS = 5L;
    private static final long DATACENTER_BITS = 5L;
    private static final long SEQUENCE_BITS = 12L;
    private static final long MAX_SEQUENCE = ~(-1L << SEQUENCE_BITS);
    private static final long WORKER_SHIFT = SEQUENCE_BITS;
    private static final long DATACENTER_SHIFT = SEQUENCE_BITS + WORKER_BITS;
    private static final long TIMESTAMP_SHIFT = SEQUENCE_BITS + WORKER_BITS + DATACENTER_BITS;

    private final Clock clock;
    private final long workerId;
    private final long datacenterId;
    private long lastTimestamp = -1L;
    private long sequence = 0L;

    public SnowflakeIdGen(Clock clock, long workerId, long datacenterId) {
        if (workerId < 0 || workerId > 31) {
            throw new IllegalArgumentException("workerId 必须在 0..31: " + workerId);
        }
        if (datacenterId < 0 || datacenterId > 31) {
            throw new IllegalArgumentException("datacenterId 必须在 0..31: " + datacenterId);
        }
        this.clock = clock;
        this.workerId = workerId;
        this.datacenterId = datacenterId;
    }

    @Override
    public synchronized String nextId() {
        long now = clock.nowMs();
        if (now < lastTimestamp) {
            // 时钟回拨：等回拨量，最多 5ms
            long wait = Math.min(5L, lastTimestamp - now);
            sleepQuietly(wait);
            now = clock.nowMs();
            if (now < lastTimestamp) {
                now = lastTimestamp;
            }
        }
        if (now == lastTimestamp) {
            sequence = (sequence + 1) & MAX_SEQUENCE;
            if (sequence == 0) {
                now = waitNextMillis(lastTimestamp);
                lastTimestamp = now;
            }
        } else {
            sequence = 0L;
            lastTimestamp = now;
        }
        return Long.toString(((now - EPOCH_MS) << TIMESTAMP_SHIFT)
                | (datacenterId << DATACENTER_SHIFT)
                | (workerId << WORKER_SHIFT)
                | sequence);
    }

    private long waitNextMillis(long last) {
        long now = clock.nowMs();
        while (now <= last) {
            sleepQuietly(1L);
            now = clock.nowMs();
        }
        return now;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}