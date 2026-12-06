package com.echo.app.search;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 中文没有空格，FTS5 的 unicode61 会把整个连续汉字串当一个 token，所以入库前自己切词。
 *
 * 策略：汉字按"二元组"切（"报销流程" → 报销/销流/流程），英文/数字按词切并转小写。
 * 二元组的好处是零依赖、召回高；坏处是索引行数约为字数的 1.5 倍，10 万切片量级仍然可控。
 */
public final class Tokenizer {

    /** 高频虚词切出来的二元组没有区分度，直接丢掉。 */
    private static final Set<String> STOP = Set.of(
            "的", "了", "是", "在", "和", "我", "你", "他", "她", "它", "们", "这", "那", "有", "没",
            "就", "都", "也", "很", "把", "被", "让", "给", "对", "从", "到", "为", "以", "而", "并");

    private static final int MAX_TOKENS = 400;

    private Tokenizer() {
    }

    public static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        StringBuilder cjk = new StringBuilder();
        StringBuilder latin = new StringBuilder();
        for (int i = 0; i < text.length() && out.size() < MAX_TOKENS; i++) {
            char c = text.charAt(i);
            if (isCjk(c)) {
                flushLatin(latin, out);
                cjk.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                flushCjk(cjk, out);
                latin.append(c);
            } else {
                flushLatin(latin, out);
                flushCjk(cjk, out);
            }
        }
        flushLatin(latin, out);
        flushCjk(cjk, out);
        return out;
    }

    private static void flushLatin(StringBuilder buf, List<String> out) {
        if (buf.length() == 0) {
            return;
        }
        String word = buf.toString().toLowerCase(Locale.ROOT);
        buf.setLength(0);
        if (word.length() >= 2 && !STOP.contains(word)) {
            out.add(word);
        }
    }

    private static void flushCjk(StringBuilder buf, List<String> out) {
        if (buf.length() == 0) {
            return;
        }
        String run = buf.toString();
        buf.setLength(0);
        if (run.length() == 1) {
            if (!STOP.contains(run)) {
                out.add(run);
            }
            return;
        }
        for (int i = 0; i + 1 < run.length(); i++) {
            String bigram = run.substring(i, i + 2);
            if (!STOP.contains(bigram)) {
                out.add(bigram);
            }
        }
    }

    private static boolean isCjk(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }
}
