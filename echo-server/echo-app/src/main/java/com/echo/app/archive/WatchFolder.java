package com.echo.app.archive;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 目录监听导入（P2）：把录音丢进 "inbox" 目录就自动入库。
 * 关键点不是"监听"，而是**别在文件还没拷贝完的时候抢跑**：
 * 只在文件大小连续 2 次探测不变、且最后修改时间已过去抖窗口时才导入。
 */
public class WatchFolder implements AutoCloseable {

    static final long DEFAULT_DEBOUNCE_MS = 2_000;

    private final Path dir;
    private final Consumer<Path> importer;
    private final long debounceMs;
    private final Set<String> imported = new HashSet<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "watch-folder");
        t.setDaemon(true);
        return t;
    });
    private WatchService watchService;
    private volatile boolean closed;

    public WatchFolder(Path dir, Consumer<Path> importer) {
        this(dir, importer, DEFAULT_DEBOUNCE_MS);
    }

    public WatchFolder(Path dir, Consumer<Path> importer, long debounceMs) {
        this.dir = dir;
        this.importer = importer;
        this.debounceMs = debounceMs;
    }

    public void start() {
        try {
            Files.createDirectories(dir);
            watchService = FileSystems.getDefault().newWatchService();
            dir.register(watchService, StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY);
        } catch (IOException e) {
            throw new IllegalStateException("无法监听目录：" + dir, e);
        }
        Thread loop = new Thread(this::loop, "watch-folder-loop");
        loop.setDaemon(true);
        loop.start();
        // 启动时先扫一遍，重启不会漏掉已存在的文件
        scanNow();
    }

    private void loop() {
        while (!closed) {
            WatchKey key;
            try {
                key = watchService.take();
            } catch (InterruptedException | ClosedWatchServiceException e) {
                return;
            }
            for (var event : key.pollEvents()) {
                Object ctx = event.context();
                if (ctx instanceof Path p) {
                    scheduleCheck(dir.resolve(p));
                }
            }
            key.reset();
        }
    }

    /** 去抖：同一个文件被多次 MODIFY 只排一次检查。 */
    void scheduleCheck(Path file) {
        String key = file.toAbsolutePath().toString();
        synchronized (imported) {
            if (imported.contains(key)) {
                return;
            }
        }
        timer.schedule(() -> maybeImport(file), debounceMs, TimeUnit.MILLISECONDS);
    }

    /** 立即扫一遍目录里所有还没导入的文件（启动时、或测试直接调用）。 */
    public void scanNow() {
        try (var stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile).forEach(this::maybeImport);
        } catch (IOException e) {
            throw new IllegalStateException("扫描目录失败：" + dir, e);
        }
    }

    void maybeImport(Path file) {
        if (closed || !Files.isRegularFile(file)) {
            return;
        }
        String key = file.toAbsolutePath().toString();
        synchronized (imported) {
            if (imported.contains(key)) {
                return;
            }
        }
        try {
            long size1 = Files.size(file);
            long modified = Files.getLastModifiedTime(file).toMillis();
            if (System.currentTimeMillis() - modified < debounceMs) {
                // 还在写：过一次去抖窗口再看
                scheduleCheck(file);
                return;
            }
            Thread.sleep(50);
            long size2 = Files.size(file);
            if (size1 != size2) {
                scheduleCheck(file);
                return;
            }
            importer.accept(file);
            synchronized (imported) {
                imported.add(key);
            }
        } catch (IOException e) {
            // 文件被删或不可读：等下一次事件
            scheduleCheck(file);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 测试用：把文件标记为已处理（避免真实导入）。 */
    public boolean wasImported(Path file) {
        synchronized (imported) {
            return imported.contains(file.toAbsolutePath().toString());
        }
    }

    @Override
    public void close() {
        closed = true;
        timer.shutdownNow();
        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException ignored) {
                // 关闭失败不影响退出
            }
        }
    }
}
