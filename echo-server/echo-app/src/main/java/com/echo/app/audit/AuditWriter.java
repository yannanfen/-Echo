package com.echo.app.audit;

import com.echo.port.audit.AuditEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 审计写入器：业务线程只做 offer，永不阻塞。
 *
 * 满了就丢并计数（`dropped`）——审计是"账本"，不是业务的前提条件，
 * 让账本写不进去就卡住上传/转写是本末倒置。
 */
public class AuditWriter {

    private static final Logger log = LoggerFactory.getLogger(AuditWriter.class);

    static final int DEFAULT_CAPACITY = 10_000;
    static final int BATCH_SIZE = 500;

    private final BlockingQueue<AuditEvent> queue;
    private final JdbcAuditDao dao;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong written = new AtomicLong();
    private volatile boolean running = true;
    private Thread thread;

    public AuditWriter(JdbcAuditDao dao) {
        this(dao, DEFAULT_CAPACITY);
    }

    public AuditWriter(JdbcAuditDao dao, int capacity) {
        this.dao = dao;
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    public void start() {
        if (thread != null) {
            return;
        }
        thread = new Thread(this::loop, "audit-writer");
        thread.setDaemon(true);
        thread.start();
    }

    /** 业务线程调用：不阻塞、不抛异常。 */
    public boolean offer(AuditEvent event) {
        if (event == null) {
            return false;
        }
        if (!queue.offer(event)) {
            dropped.incrementAndGet();
            return false;
        }
        return true;
    }

    private void loop() {
        List<AuditEvent> batch = new ArrayList<>(BATCH_SIZE);
        while (running || !queue.isEmpty()) {
            try {
                AuditEvent first = queue.poll(200, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, BATCH_SIZE - batch.size());
                flush(batch);
                batch.clear();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (RuntimeException e) {
                // 落库失败：这批丢了，但不能再往队列里塞，否则会死循环
                log.warn("审计批量写入失败，丢弃 {} 条：{}", batch.size(), e.toString());
                dropped.addAndGet(batch.size());
                batch.clear();
            }
        }
    }

    private void flush(List<AuditEvent> batch) {
        dao.insertBatch(batch);
        written.addAndGet(batch.size());
    }

    /** 停机时把队列里剩下的写掉。 */
    public void stop() {
        running = false;
        if (thread != null) {
            try {
                thread.join(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        List<AuditEvent> rest = new ArrayList<>();
        queue.drainTo(rest);
        flush(rest);
    }

    /** 测试用：同步把队列里现有的全部写掉。 */
    public void flushNow() {
        List<AuditEvent> rest = new ArrayList<>();
        queue.drainTo(rest);
        flush(rest);
    }

    public long dropped() {
        return dropped.get();
    }

    public long written() {
        return written.get();
    }

    public int queued() {
        return queue.size();
    }
}
