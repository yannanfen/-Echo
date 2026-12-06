package com.echo.app.transcribe;

/** 相邻段有 400ms 重叠，识别结果会重复一小截；用"最长公共后缀=前缀"裁掉。 */
public final class OverlapMerger {

    private static final int MAX_OVERLAP_CHARS = 60;
    private static final int MIN_OVERLAP_CHARS = 4;

    private OverlapMerger() {
    }

    public static String merge(String left, String right) {
        if (left == null || left.isBlank()) {
            return right == null ? "" : right.strip();
        }
        if (right == null || right.isBlank()) {
            return left.strip();
        }
        String a = left.strip();
        String b = right.strip();
        int max = Math.min(MAX_OVERLAP_CHARS, Math.min(a.length(), b.length()));
        for (int k = max; k >= MIN_OVERLAP_CHARS; k--) {
            if (a.endsWith(b.substring(0, k))) {
                return (a + b.substring(k)).strip();
            }
        }
        return (a + " " + b).strip();
    }
}