package com.echo.app.search;

import com.echo.app.meeting.MeetingDao;
import com.echo.port.model.Meeting;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 把 DAO 的 Doc 变成前端能直接用的 SearchHit：补会议标题、截 200 字片段。 */
public class HitAssembler {

    public static final int SNIPPET_CHARS = 200;

    private final MeetingDao meetingDao;

    public HitAssembler(MeetingDao meetingDao) {
        this.meetingDao = meetingDao;
    }

    public List<SearchHit> assemble(List<SearchDao.Hit> hits, String queryText) {
        Map<String, String> titles = new HashMap<>();
        List<SearchHit> out = new ArrayList<>(hits.size());
        for (SearchDao.Hit hit : hits) {
            SearchDao.Doc doc = hit.doc();
            String title = titles.computeIfAbsent(doc.meetingId(),
                    id -> meetingDao.findById(id).map(Meeting::title).orElse("(未知会议)"));
            // 用相对音频偏移（seg_start/seg_end），前端要显示的是"第几分钟说的"，
            // 不是绝对时间戳；绝对时间在搜索过滤时用到，不返回给界面。
            out.add(new SearchHit(doc.chunkId(), doc.meetingId(), title, doc.segStart(), doc.segEnd(),
                    snippet(doc.text(), queryText), doc.text(), hit.score()));
        }
        return out;
    }

    /** 片段：从命中词前后各取一点，最多 200 字，避免一屏塞不下。 */
    public static String snippet(String text, String queryText) {
        if (text == null) {
            return "";
        }
        if (text.length() <= SNIPPET_CHARS) {
            return text;
        }
        int at = queryText == null ? -1 : text.indexOf(queryText);
        if (at < 0 && queryText != null) {
            for (String token : Tokenizer.tokenize(queryText)) {
                at = text.indexOf(token);
                if (at >= 0) {
                    break;
                }
            }
        }
        int start = at < 0 ? 0 : Math.max(0, at - SNIPPET_CHARS / 3);
        int end = Math.min(text.length(), start + SNIPPET_CHARS);
        String piece = text.substring(start, end);
        return (start > 0 ? "…" : "") + piece + (end < text.length() ? "…" : "");
    }
}
