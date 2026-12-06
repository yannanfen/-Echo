package com.echo.app.archive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchFolderTest {

    @Test
    @Timeout(20)
    void copiesIntoInboxAreImportedExactlyOnce() throws Exception {
        Path dir = Files.createTempDirectory("echo-inbox");
        List<Path> imported = new CopyOnWriteArrayList<>();
        try (WatchFolder folder = new WatchFolder(dir, imported::add, 200)) {
            folder.start();
            Path file = dir.resolve("周会.m4a");
            Files.writeString(file, "fake audio", StandardCharsets.UTF_8);
            // 模拟还在写：内容追加一次
            Thread.sleep(120);
            Files.writeString(file, "fake audio more", StandardCharsets.UTF_8);

            long deadline = System.currentTimeMillis() + 10_000;
            while (imported.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            Thread.sleep(600); // 再去抖窗口，确认不会重复导入
            assertEquals(1, imported.size(), "同一个文件只能导入一次：" + imported);
            assertEquals(file.toAbsolutePath(), imported.get(0).toAbsolutePath());
            assertTrue(folder.wasImported(file));
        }
    }

    @Test
    @Timeout(20)
    void freshlyModifiedFileIsNotImportedBeforeDebounce() throws Exception {
        Path dir = Files.createTempDirectory("echo-inbox");
        List<Path> imported = new CopyOnWriteArrayList<>();
        try (WatchFolder folder = new WatchFolder(dir, imported::add, 300)) {
            Path file = dir.resolve("正在拷.m4a");
            Files.writeString(file, "x", StandardCharsets.UTF_8);
            Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
            folder.maybeImport(file);
            assertTrue(imported.isEmpty(), "刚写过的文件不能立刻导入");
        }
    }

    @Test
    @Timeout(20)
    void scanNowImportsExistingFilesAndSkipsDirectories() throws Exception {
        Path dir = Files.createTempDirectory("echo-inbox");
        Files.createDirectories(dir.resolve("sub"));
        Files.writeString(dir.resolve("old.m4a"), "x", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(dir.resolve("old.m4a"), FileTime.from(1, TimeUnit.HOURS));
        List<Path> imported = new CopyOnWriteArrayList<>();
        try (WatchFolder folder = new WatchFolder(dir, imported::add, 10)) {
            folder.scanNow();
            assertEquals(1, imported.size());
            assertTrue(imported.get(0).getFileName().toString().equals("old.m4a"));
        }
    }
}
