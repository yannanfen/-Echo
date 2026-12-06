package com.echo.app.archive;

import com.echo.port.model.MeetingMeta;
import com.echo.port.model.Segment;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.regex.Pattern;

/** 目录模板与文件名的渲染。文件名跨平台安全、可读、长度可控。 */
public final class FileNamer {

    /** Windows 不允许的字符 + 换行。 */
    private static final Pattern ILLEGAL = Pattern.compile("[\\\\/:*?\"<>|\\r\\n]");
    private static final Pattern BLANKS = Pattern.compile("\\s+");
    /** 文件名主体上限（码点），避免超过 255 字节的路径限制。 */
    static final int MAX_BASE_LENGTH = 80;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
            .withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM")
            .withZone(ZoneId.systemDefault());

    private FileNamer() {
    }

    /** {project} {tag} {yyyy-MM} {yyyy-MM-dd} → 目录相对路径。 */
    public static String renderDir(String template, MeetingMeta meta, String project, String tag) {
        String t = template == null || template.isBlank() ? "未归档/{yyyy-MM}" : template;
        Instant at = Instant.ofEpochMilli(meta.startedAtMs());
        String out = t
                .replace("{project}", project == null || project.isBlank() ? "未分项目" : safe(project))
                .replace("{tag}", tag == null || tag.isBlank() ? "未打标" : safe(tag))
                .replace("{yyyy-MM-dd}", DATE.format(at))
                .replace("{yyyy-MM}", MONTH.format(at));
        // 模板里用户可能写了空白段，去掉空目录层次
        StringBuilder sb = new StringBuilder();
        for (String part : out.split("[/\\\\]")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('/');
            }
            sb.append(safe(p));
        }
        return sb.isEmpty() ? "未归档" : sb.toString();
    }

    /**
     * 文件名主体：日期_标题_N人。seq>1 时追加 " (n)"——Windows 上同名会覆盖，必须由调用方决定序号。
     */
    public static String baseName(MeetingMeta meta, int speakerCount, int seq) {
        String title = safe(meta.title());
        // 标题全是符号/空白时，safe() 之后只剩空串或下划线，必须给个占位名
        if (title.isBlank() || title.replace("_", "").isBlank()) {
            title = "未命名会议";
        }
        String raw = DATE.format(Instant.ofEpochMilli(meta.startedAtMs())) + "_" + title + "_" + speakerCount + "人";
        String base = truncate(safe(raw), MAX_BASE_LENGTH);
        return seq > 1 ? base + " (" + seq + ")" : base;
    }

    /** 以第一段说话人数量兜底（没有说话人时按 1 人算）。 */
    public static int speakerCount(List<Segment> segments) {
        return (int) segments.stream()
                .map(Segment::speaker)
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .count();
    }

    static String safe(String s) {
        if (s == null) {
            return "";
        }
        String out = ILLEGAL.matcher(s).replaceAll("_");
        out = BLANKS.matcher(out).replaceAll(" ").trim();
        // Windows 不允许文件名以点或空格结尾
        while (out.endsWith(".") || out.endsWith(" ")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    static String truncate(String s, int maxCodePoints) {
        if (s.codePointCount(0, s.length()) <= maxCodePoints) {
            return s;
        }
        int end = s.offsetByCodePoints(0, maxCodePoints);
        return s.substring(0, end);
    }
}
