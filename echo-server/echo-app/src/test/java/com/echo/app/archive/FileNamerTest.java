package com.echo.app.archive;

import com.echo.port.model.MeetingMeta;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileNamerTest {

    private static MeetingMeta meta(String title) {
        return new MeetingMeta("m1", title, 1_700_000_000_000L, 60_000, 3);
    }

    @Test
    void removesCharactersWindowsRejects() {
        String name = FileNamer.baseName(meta("a/b\\c:d*e?f\"g<h>i|j"), 3, 1);
        assertFalse(name.contains("/"));
        assertFalse(name.contains("\\"));
        assertFalse(name.contains(":"));
        assertFalse(name.contains("*"));
        assertFalse(name.contains("?"));
        assertFalse(name.contains("\""));
        assertFalse(name.contains("<"));
        assertFalse(name.contains(">"));
        assertFalse(name.contains("|"));
    }

    @Test
    void stripsTrailingDotsAndSpaces() {
        String name = FileNamer.baseName(meta("季度评审...  "), 3, 1);
        assertFalse(name.endsWith("."));
        assertFalse(name.endsWith(" "));
    }

    @Test
    void keepsEmojiButLosesNothingElse() {
        String name = FileNamer.baseName(meta("发布会 🚀 复盘"), 5, 1);
        assertTrue(name.contains("🚀"), name);
        assertTrue(name.contains("5人"), name);
    }

    @Test
    void veryLongTitleIsTruncated() {
        String longTitle = "很长的标题".repeat(60);
        String name = FileNamer.baseName(meta(longTitle), 3, 1);
        // 日期(10) + 下划线 + 标题(≤80) + _N人
        assertTrue(name.codePointCount(0, name.length()) <= 10 + 1 + 80 + 4, name.length() + " 字符：" + name);
    }

    @Test
    void pureSymbolTitleFallsBackToPlaceholder() {
        String name = FileNamer.baseName(meta("///???"), 3, 1);
        assertTrue(name.contains("未命名"), name);
    }

    @Test
    void directoryTemplateRendersDateParts() {
        String dir = FileNamer.renderDir("回声笔记/{yyyy-MM}", meta("周会"), null, null);
        assertEquals("回声笔记/2023-11", dir);
        // 未知占位符原样保留，方便用户发现拼错了
        assertEquals("x/{unknown}", FileNamer.renderDir("x/{unknown}", meta("周会"), null, null));
    }

    @Test
    void secondMeetingWithSameTitleGetsSuffix() {
        String first = FileNamer.baseName(meta("周会"), 3, 1);
        String second = FileNamer.baseName(meta("周会"), 3, 2);
        assertFalse(first.equals(second), "同标题不同序号必须生成不同文件名");
        assertTrue(second.endsWith(" (2)"), second);
    }
}
