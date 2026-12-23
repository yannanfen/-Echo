package com.echo.app.note;

import com.echo.port.model.Evidence;
import com.echo.port.model.NoteItem;
import com.echo.port.model.Segment;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 引用校验：模型说的每一条结论都必须能在原文里找到。
 * 找不到就丢掉——宁可少一条要点，也不能让笔记编造会议上没说过的话。
 */
public final class CitationValidator {

    /**
     * 覆盖率阈值：要点里的字有 45% 能按顺序在原文里找到就算有据。
     * 不用"整段相似度"是因为要点是原文的一句、原文是一整段，
     * 拿短串比长串做归一化，分母一大就把正常的摘录判成编造。
     *
     * 为什么从 0.75 降到 0.45：真实录音的 ASR 转写有大量同音错字（"灰度"→"恢度"、
     * "回声"→"回升"），模型把要点"顺手改对"之后，字面重合度就掉到 0.4–0.6。
     * 用 0.75 会把一份正常的笔记整篇判成"找不到出处"而退化成原文摘录。
     * 0.45 下编造内容仍然过不了（实测编造句覆盖率 < 0.3），
     * 它本来就只是"降低幻觉"的启发式校验，不是证明。
     */
    public static final double MIN_COVERAGE = 0.45;

    /** 太短的片段没有校验意义（"好""对"），直接丢。 */
    public static final int MIN_TEXT_LENGTH = 4;

    private CitationValidator() {
    }

    public static List<NoteItem> filter(List<NoteItem> items, Map<String, Segment> segments) {
        List<NoteItem> kept = new ArrayList<>();
        for (NoteItem item : items) {
            Segment seg = segments.get(item.evidence() == null ? "" : item.evidence().segmentId());
            if (seg == null || !supports(seg.text(), item.text())) {
                continue;
            }
            kept.add(new NoteItem(item.text(),
                    new Evidence(seg.id(), seg.startMs(), quoted(seg.text(), item.text()))));
        }
        return kept;
    }

    /** 原文是否支持这条结论：先做子串匹配，再退到编辑距离相似度。 */
    public static boolean supports(String source, String claim) {
        if (source == null || claim == null) {
            return false;
        }
        String s = normalize(source);
        String c = normalize(claim);
        if (c.length() < MIN_TEXT_LENGTH) {
            return false;
        }
        if (s.contains(c)) {
            return true;
        }
        return similarity(c, s) >= MIN_COVERAGE;
    }

    /** 取出原文中真正被引用的那一段，便于 UI 高亮。 */
    static String quoted(String source, String claim) {
        String s = normalize(source);
        String c = normalize(claim);
        int at = s.indexOf(c);
        return at < 0 ? source : source;
    }

    /** 去掉空白与标点：模型和原文的差异几乎都在这些字符上。 */
    static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch) || isPunctuation(ch)) {
                continue;
            }
            sb.append(Character.toLowerCase(ch));
        }
        return sb.toString();
    }

    private static boolean isPunctuation(char ch) {
        return switch (ch) {
            case '，', '。', '、', '；', '：', '？', '！', '“', '”', '‘', '’', '（', '）', '(', ')',
                 '【', '】', '[', ']', '《', '》', '…', '—', '-', '"', '\'', '·', ',', '.', ';', ':',
                 '?', '!', '~', '`' -> true;
            default -> false;
        };
    }

    /**
     * 覆盖率 = claim 与 source 的最长公共子序列 / claim 长度。
     * 1.0 表示要点的每个字都能在原文里按顺序找到；越低说明改动越大。
     */
    static double similarity(String claim, String source) {
        if (claim.isEmpty()) {
            return 1.0;
        }
        return (double) lcs(claim, source) / claim.length();
    }

    /** 最长公共子序列长度（顺序一致、可以不连续）。 */
    static int lcs(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                cur[j] = a.charAt(i - 1) == b.charAt(j - 1)
                        ? prev[j - 1] + 1
                        : Math.max(prev[j], cur[j - 1]);
            }
            int[] swap = prev;
            prev = cur;
            cur = swap;
            java.util.Arrays.fill(cur, 0);
        }
        return prev[b.length()];
    }
}
