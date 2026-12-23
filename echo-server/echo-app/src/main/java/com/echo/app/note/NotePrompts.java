package com.echo.app.note;

import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;

import java.util.List;
import java.util.Locale;

/**
 * 笔记 Prompt。版本号和文案一起改：prompt 一改，历史笔记的可比性就变了，
 * 所以版本号要进库（summary.prompt_version），方便回溯"这版笔记是哪套提示词生成的"。
 */
public final class NotePrompts {

    public static final String VERSION = "v2-2026-12";

    private static final String RULES = """
            你是一名严谨的会议秘书。你只能依据给定的会议转写写笔记，不允许补充转写里没有的信息。
            输出必须是一个 JSON 对象，不要输出 markdown 代码块、不要输出解释文字：
            {
              "summary": "3–5 句话的会议摘要",
              "keyPoints": [{"text": "一条结论", "segmentId": "出处段落 id"}],
              "todos": [{"text": "待办事项", "owner": "负责人，原文没提到就写空字符串",
                         "dueDate": "YYYY-MM-DD，原文没提到就写空字符串", "segmentId": "出处段落 id"}]
            }
            规则：
            1. keyPoints 3–6 条，todos 可以为空数组；每条都必须给出 segmentId。
            2. segmentId 只能取转写里出现过的 [s-xxx] 值，写错整条会被丢弃。
            3. 摘要和要点用中文，保留数字、人名、日期这些事实，不要写"大家讨论了……"这种空话。
            4. keyPoints 和 todos 的 text 要尽量沿用原文措辞：可以删口头禅、合并重复、改标点、
               改正明显的同音错别字，但不要扩写、不要换成另一套说法，方便回原文核对出处。
            """;

    private NotePrompts() {
    }

    /** 单次调用：转写不长时直接整段喂给模型。 */
    public static String single(String transcriptBlock) {
        return RULES + "\n【会议转写】\n" + transcriptBlock + "\n\n请输出 JSON。";
    }

    /** map 阶段：把长转写切成几块，每块先压成要点，保留出处 id。 */
    public static String mapPart(int index, int total, String block) {
        return """
                这是长会议转写的第 %d/%d 块。请只输出这一块的要点，每行一条，行首保留出处 id，
                格式：[s-xxx] 一句话要点。不要输出其它内容。
                【转写片段】
                %s
                """.formatted(index, total, block);
    }

    /** reduce 阶段：把各块要点合成最终 JSON。 */
    public static String reduce(List<String> partNotes) {
        return RULES + "\n【各部分要点（已按块整理）】\n" + String.join("\n", partNotes)
                + "\n\n请据此输出最终 JSON。";
    }

    /** 把转写渲染成"带 id 和时间"的文本块，模型引用时照抄 id 即可。 */
    public static String render(TranscriptView view) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : view.segments()) {
            if (s.text() == null || s.text().isBlank()) {
                continue;
            }
            sb.append('[').append(s.id()).append("] (")
                    .append(clock(s.startMs())).append("-").append(clock(s.endMs())).append(") ")
                    .append(s.text().trim()).append('\n');
        }
        return sb.toString();
    }

    /** 降级时用的纯文本摘要：不调模型，截原文开头，保证笔记页不至于空白。 */
    public static String degradedSummary(TranscriptView view) {
        StringBuilder sb = new StringBuilder();
        for (Segment s : view.segments()) {
            if (s.text() == null || s.text().isBlank()) {
                continue;
            }
            sb.append(s.text().trim());
            if (sb.length() > 600) {
                break;
            }
        }
        String head = sb.length() > 600 ? sb.substring(0, 600) + "……" : sb.toString();
        return "（模型不可用，以下为原文摘录，未生成要点）\n" + head;
    }

    static String clock(long ms) {
        long total = ms / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60);
    }
}
