package com.echo.app.archive;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecycleBinTest {

    @Test
    void archivingWritesMarkdownWithAllSections() throws IOException {
        ArchiveTestEnv env = new ArchiveTestEnv();
        ArchiveService service = env.service(
                new ArchiveRule("r", "默认", 100, "ALL", "", "笔记/{yyyy-MM}", true));

        ArchiveDao.ArchiveRow row = service.archive("m1");
        Path file = Path.of(row.path());
        assertTrue(Files.exists(file), "归档文件应存在：" + file);
        String md = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(md.contains("# 周会"));
        assertTrue(md.contains("## 原文"));
        assertTrue(md.contains("今天讨论归档规则。"));
        assertTrue(md.contains("S2"));
        assertTrue(md.startsWith("# 周会"), md);
    }

    @Test
    void archivingTwiceDoesNotOverwriteFirstFile() throws IOException {
        ArchiveTestEnv env = new ArchiveTestEnv();
        ArchiveService service = env.service(
                new ArchiveRule("r", "默认", 100, "ALL", "", "笔记/{yyyy-MM}", true));

        Path first = Path.of(service.archive("m1").path());
        String firstContent = Files.readString(first, StandardCharsets.UTF_8);
        // 同一会议再归档一次：路径不同（避免覆盖），旧文件内容不变
        Path second = env.service().uniquePath(first);
        AtomicWriter.write(second, "second");
        assertEquals(firstContent, Files.readString(first, StandardCharsets.UTF_8));
        assertTrue(second.getFileName().toString().contains("(2)"), second.toString());
    }

    @Test
    void softDeleteMovesFileToRecycleBinAndRestoreBringsItBack() throws IOException {
        ArchiveTestEnv env = new ArchiveTestEnv();
        ArchiveService service = env.service(
                new ArchiveRule("r", "默认", 100, "ALL", "", "笔记/{yyyy-MM}", true));
        Path file = Path.of(service.archive("m1").path());
        String before = Files.readString(file, StandardCharsets.UTF_8);

        service.softDelete("m1");
        assertFalse(Files.exists(file), "删除后原路径应消失（进回收站）");
        assertEquals(1, service.recycleItems(10).size());
        assertTrue(service.recycleItems(10).get(0).originPath().equals(file.toString()));

        service.restore("m1");
        assertTrue(Files.exists(file), "恢复后原路径应重新出现");
        assertEquals(before, Files.readString(file, StandardCharsets.UTF_8));
        assertEquals(0, service.recycleItems(10).size());
        assertEquals("m1", service.list(10, 0).get(0).meetingId());
    }

    @Test
    void restoreWhenOriginOccupiedUsesSuffix() throws IOException {
        ArchiveTestEnv env = new ArchiveTestEnv();
        ArchiveService service = env.service(
                new ArchiveRule("r", "默认", 100, "ALL", "", "笔记/{yyyy-MM}", true));
        Path file = Path.of(service.archive("m1").path());
        service.softDelete("m1");
        // 原路径被别人占用
        AtomicWriter.write(file, "someone else");

        ArchiveDao.ArchiveRow restored = service.restore("m1");
        Path restoredPath = Path.of(restored.path());
        assertTrue(Files.exists(restoredPath));
        assertFalse(restoredPath.equals(file), "原路径被占时必须换名，不能覆盖别人");
    }
}
