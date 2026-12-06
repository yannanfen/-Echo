package com.echo.app.search;

import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 查询归一化：全角转半角、去多余空白，并把"上周三""上个月"这类说法换成绝对时间区间。
 * 解析不出来就退化成纯文本，绝不因为时间词看不懂就报错。
 */
public final class QueryNormalizer {

    /** 解析结果：清洗后的文本 + 可选时间区间（毫秒，左闭右开）。 */
    public record Query(String text, Long fromMs, Long toMs) {
    }

    /** 注意顺序：更长的词必须排在前面，否则"上上周"会被"上周"抢先匹配、"上周三"会只吃掉"上周"。 */
    private static final String TIME_WORD =
            "(上上周|本周[一二三四五六日天]|上周[一二三四五六日天]|今天|昨天|前天|本周|这周|上周|上个月|上月)";

    private static final Pattern TRAILING_TIME = Pattern.compile("(?:，|,|\\s)?" + TIME_WORD + "$");

    /** 时间词放句首（"昨天 站会说了什么"）同样常见，统一支持。 */
    private static final Pattern LEADING_TIME = Pattern.compile("^" + TIME_WORD + "(?:，|,|\\s)?");

    private QueryNormalizer() {
    }

    public static Query normalize(String raw, long nowMs) {
        String text = raw == null ? "" : raw;
        text = Normalizer.normalize(text, Normalizer.Form.NFKC).trim();
        text = text.replaceAll("\\s+", " ");

        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();

        Matcher m = TRAILING_TIME.matcher(text);
        if (m.find()) {
            String word = m.group(1);
            String head = text.substring(0, m.start()).trim();
            long[] range = rangeFor(word, today, zone);
            if (range == null) {
                return new Query(text, null, null);
            }
            return new Query(head.isBlank() ? text : head, range[0], range[1]);
        }
        Matcher leading = LEADING_TIME.matcher(text);
        if (leading.find()) {
            String word = leading.group(1);
            long[] range = rangeFor(word, today, zone);
            if (range == null) {
                return new Query(text, null, null);
            }
            String head = text.substring(leading.end()).trim();
            return new Query(head.isBlank() ? text : head, range[0], range[1]);
        }
        return new Query(text, null, null);
    }

    static long[] rangeFor(String word, LocalDate today, ZoneId zone) {
        LocalDate from;
        LocalDate to;
        switch (word) {
            case "今天":
                from = today;
                to = today.plusDays(1);
                break;
            case "昨天":
                from = today.minusDays(1);
                to = today;
                break;
            case "前天":
                from = today.minusDays(2);
                to = today.minusDays(1);
                break;
            case "本周":
            case "这周":
                from = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                to = from.plusWeeks(1);
                break;
            case "上周":
            case "上上周":
                from = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        .minusWeeks(word.equals("上周") ? 1 : 2);
                to = from.plusWeeks(1);
                break;
            case "上个月":
            case "上月":
                from = today.withDayOfMonth(1).minusMonths(1);
                to = today.withDayOfMonth(1);
                break;
            default:
                if (word.startsWith("本周") || word.startsWith("上周")) {
                    DayOfWeek dow = dayOf(word.substring(2));
                    LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                    boolean lastWeek = word.startsWith("上周");
                    from = monday.minusWeeks(lastWeek ? 1 : 0).plusDays(dow.getValue() - 1L);
                    to = from.plusDays(1);
                    break;
                }
                return null;
        }
        return new long[]{
                from.atStartOfDay(zone).toInstant().toEpochMilli(),
                to.atStartOfDay(zone).toInstant().toEpochMilli()};
    }

    private static DayOfWeek dayOf(String ch) {
        switch (ch) {
            case "一":
                return DayOfWeek.MONDAY;
            case "二":
                return DayOfWeek.TUESDAY;
            case "三":
                return DayOfWeek.WEDNESDAY;
            case "四":
                return DayOfWeek.THURSDAY;
            case "五":
                return DayOfWeek.FRIDAY;
            case "六":
                return DayOfWeek.SATURDAY;
            default:
                return DayOfWeek.SUNDAY;
        }
    }
}
