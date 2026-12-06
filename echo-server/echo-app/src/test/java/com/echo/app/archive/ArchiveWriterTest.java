package com.echo.app.archive;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchiveWriterTest {

    @Test
    void writesContentAndCreatesParentDirectories() throws IOException {
        Path root = Files.createTempDirectory("echo-writer");
        Path target = root.resolve("a/b/c.md");
        AtomicWriter.write(target, "# 标题\n\n正文");
        assertEquals("# 标题\n\n正文", Files.readString(target, StandardCharsets.UTF_8));
    }

    @Test
    void overwritingKeepsLastContentAndLeavesNoTempFile() throws IOException {
        Path root = Files.createTempDirectory("echo-writer");
        Path target = root.resolve("note.md");
        AtomicWriter.write(target, "first");
        AtomicWriter.write(target, "second");
        assertEquals("second", Files.readString(target, StandardCharsets.UTF_8));
        try (Stream<Path> files = Files.list(root)) {
            List<String> names = files.map(p -> p.getFileName().toString()).toList();
            assertTrue(names.stream().noneMatch(n -> n.endsWith(".tmp")), "临时文件必须改名或删除：" + names);
        }
    }

    @Test
    void failureLeavesOldContentUntouchedAndNoHalfFile() throws IOException {
        Path root = Files.createTempDirectory("echo-writer");
        Path parentAsFile = root.resolve("occupied");
        Files.writeString(parentAsFile, "i am a file");
        Path target = parentAsFile.resolve("note.md");

        assertThrows(IOException.class, () -> AtomicWriter.write(target, "content"));
        // 目标路径必须不存在，且同级目录里不应残留 .tmp
        assertTrue(!Files.exists(target));
        try (Stream<Path> files = Files.list(root)) {
            assertTrue(files.map(p -> p.getFileName().toString()).noneMatch(n -> n.endsWith(".tmp")));
        }
    }

    @Test
    void atomicMoveKeepsOldFileWhenTargetExists() throws IOException {
        // ATOMIC_MOVE + REPLACE_EXISTING 在 Windows 上应直接替换，不产生半截内容
        Path root = Files.createTempDirectory("echo-writer");
        Path target = root.resolve("x.md");
        Files.writeString(target, "old");
        AtomicWriter.write(target, "new");
        assertEquals("new", Files.readString(target, StandardCharsets.UTF_8));
    }
}
