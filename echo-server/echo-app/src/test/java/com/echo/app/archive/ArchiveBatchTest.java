package com.echo.app.archive;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T5.12：100 场会议归档压测——同名会议不得互相覆盖，总耗时应远小于 30 秒。 */
class ArchiveBatchTest {

    @Test
    void hundredMeetingsArchiveWithoutLosingFiles() {
        ArchiveTestEnv env = new ArchiveTestEnv();
        ArchiveService service = env.service(
                new ArchiveRule("r", "默认", 100, "ALL", "", "笔记/{yyyy-MM}", true));

        // 100 场会议，标题故意一半重名（检验 (2)(3) 序号）
        for (int i = 0; i < 100; i++) {
            String id = "m" + i;
            String title = i % 2 == 0 ? "周会" : "评审-" + i;
            env.query.add(id, title, 1_700_000_000_000L + i * 3_600_000L, 1_800_000L, 3);
            env.query.segment(id, "s-" + i, 0, 0, 30_000, "第 " + i + " 场会议的原文。", "S1");
        }

        long start = System.nanoTime();
        Set<String> paths = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String path = service.archive("m" + i).path();
            assertTrue(paths.add(path), "第 " + i + " 场归档路径重复（会覆盖别人的文件）：" + path);
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(100, paths.size());
        for (String p : paths) {
            assertTrue(java.nio.file.Files.exists(java.nio.file.Path.of(p)), "文件没落盘：" + p);
        }
        assertTrue(elapsedMs < 30_000, "100 场归档耗时 " + elapsedMs + "ms，超过 30 秒");
        System.out.println("[bench] 100 场归档耗时 " + elapsedMs + "ms，文件数 " + paths.size());
    }
}
