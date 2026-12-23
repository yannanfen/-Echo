package com.echo.app.note;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.LlmPort;
import com.echo.port.MeetingQueryPort;
import com.echo.port.model.ActionItem;
import com.echo.port.model.Evidence;
import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;
import com.echo.port.model.Note;
import com.echo.port.model.NoteItem;
import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 转写 → 笔记。三步：出 prompt（长会议先 map-reduce）→ 解析 JSON → 校验引用。
 * 任何一步失败都退到"纯文本摘要"，笔记页永远不会因为模型抽风而整页报错。
 */
public class NoteGenerator {

    /**
     * 超过这么多字符才走 map-reduce，避免超出上下文。
     * 实测一小时会议（~1.7 万字）单次调用足够（deepseek-flash 128k 上下文）；
     * 而 map-reduce 的中间要点是模型二次改写，出处 id 容易对不上原文，引用校验会整篇打回。
     * 所以常规时长的会议直接单次调用，既更准也更快。
     */
    static final int SINGLE_CALL_CHARS = 20000;
    /** map 阶段每块的字数。 */
    static final int PART_CHARS = 2500;
    /** 解析/校验失败后的重试次数（不含首次）。 */
    static final int RETRIES = 2;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MeetingQueryPort query;
    private final LlmPort llm;
    private final NoteDao noteDao;
    private final com.echo.app.meeting.MeetingDao meetingDao;

    public NoteGenerator(MeetingQueryPort query, LlmPort llm, NoteDao noteDao,
                         com.echo.app.meeting.MeetingDao meetingDao) {
        this.query = query;
        this.llm = llm;
        this.noteDao = noteDao;
        this.meetingDao = meetingDao;
    }

    /** 生成并落库；返回实际写入的笔记（degraded=true 表示走了降级）。 */
    public Note generate(String meetingId) {
        TranscriptView view = query.getTranscript(meetingId);
        if (view.segments().isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "会议还没有转写内容，不能生成笔记：" + meetingId);
        }
        meetingDao.updateStatus(meetingId, "SUMMARIZING");

        Map<String, Segment> index = new HashMap<>();
        for (Segment s : view.segments()) {
            index.put(s.id(), s);
        }

        Note note = null;
        String model = "unknown";
        for (int attempt = 0; attempt <= RETRIES && note == null; attempt++) {
            try {
                String prompt = attempt == 0 ? singlePrompt(view) : retryPrompt(view);
                LlmResponse resp = llm.complete(LlmRequest.json(prompt));
                model = resp.model() == null ? "unknown" : resp.model();
                note = parse(resp.text(), meetingId, index);
            } catch (BusinessException e) {
                if (e.errorCode() == ErrorCode.NO_PROVIDER) {
                    break;
                }
            } catch (RuntimeException e) {
                // 解析失败继续重试；最后一次失败后统一降级。
                // 原因写进日志，不然线上只看到"降级"两个字，完全无从排查。
                System.getLogger("echo.note").log(System.Logger.Level.WARNING,
                        "笔记生成第 " + attempt + " 次失败：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }

        if (note == null) {
            note = degraded(meetingId, view);
            model = "degraded";
        }

        noteDao.save(meetingId, note, model);
        noteDao.replaceChunks(meetingId, NoteChunker.chunk(view.segments()));
        meetingDao.updateStatus(meetingId, "DONE");
        return note;
    }

    private String singlePrompt(TranscriptView view) {
        String block = NotePrompts.render(view);
        if (block.length() <= SINGLE_CALL_CHARS) {
            return NotePrompts.single(block);
        }
        List<String> parts = split(block, PART_CHARS);
        List<String> notes = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            LlmResponse part = llm.complete(LlmRequest.text(NotePrompts.mapPart(i + 1, parts.size(), parts.get(i))));
            notes.add(part.text());
        }
        return NotePrompts.reduce(notes);
    }

    private String retryPrompt(TranscriptView view) {
        // 重试时不再截断转写：以前的 substring(0, 6000) 会把一小时会议的后 3/4 静默丢掉，
        // 生成一份"看起来正常、其实只总结了前 20 分钟"的笔记——比降级更危险。
        String block = NotePrompts.render(view);
        return NotePrompts.single(block)
                + "\n注意：上一次输出无法解析或没有任何 segmentId 命中原文。请只输出 JSON，segmentId 必须逐字照抄 [s-xxx]。";
    }

    /** 解析 JSON → 校验引用。全部被丢掉时抛异常让上层重试。 */
    Note parse(String raw, String meetingId, Map<String, Segment> index) {
        JsonNode root = readJson(raw);
        String summary = root.path("summary").asText("").trim();
        List<NoteItem> points = new ArrayList<>();
        for (JsonNode p : root.path("keyPoints")) {
            String text = p.path("text").asText("").trim();
            String segId = p.path("segmentId").asText("").trim();
            if (!text.isEmpty()) {
                points.add(new NoteItem(text, new Evidence(segId, 0L, "")));
            }
        }
        List<NoteItem> todos = new ArrayList<>();
        for (JsonNode t : root.path("todos")) {
            String text = t.path("text").asText("").trim();
            String segId = t.path("segmentId").asText("").trim();
            if (!text.isEmpty()) {
                todos.add(new NoteItem(text, new Evidence(segId, 0L, "")));
            }
        }

        List<NoteItem> validPoints = CitationValidator.filter(points, index);
        List<NoteItem> validTodos = CitationValidator.filter(todos, index);
        if (summary.isEmpty() && validPoints.isEmpty()) {
            throw new IllegalStateException("模型输出里既没有摘要也没有可用要点");
        }
        if (!points.isEmpty() && validPoints.isEmpty()) {
            throw new IllegalStateException("所有要点都找不到出处，按失败处理并重试");
        }

        List<ActionItem> actions = new ArrayList<>();
        for (JsonNode t : root.path("todos")) {
            String text = t.path("text").asText("").trim();
            String segId = t.path("segmentId").asText("").trim();
            boolean keep = validTodos.stream().anyMatch(v -> v.text().equals(text));
            if (!keep) {
                continue;
            }
            Segment seg = index.get(segId);
            actions.add(new ActionItem(text,
                    blankToNull(t.path("owner").asText("")),
                    blankToNull(t.path("dueDate").asText("")),
                    seg == null ? null : new Evidence(seg.id(), seg.startMs(), "")));
        }

        return new Note(meetingId, summary.isEmpty() ? "（模型没有给出摘要）" : summary,
                validPoints, actions, 0, false, NotePrompts.VERSION);
    }

    private JsonNode readJson(String raw) {
        String text = raw == null ? "" : raw.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("模型输出不是 JSON：" + abbreviate(text));
        }
        try {
            return MAPPER.readTree(text.substring(start, end + 1));
        } catch (Exception e) {
            throw new IllegalStateException("模型输出 JSON 解析失败：" + abbreviate(text), e);
        }
    }

    private Note degraded(String meetingId, TranscriptView view) {
        return new Note(meetingId, NotePrompts.degradedSummary(view), List.of(), List.of(), 0, true,
                NotePrompts.VERSION);
    }

    private static List<String> split(String block, int size) {
        List<String> parts = new ArrayList<>();
        int at = 0;
        while (at < block.length()) {
            int end = Math.min(at + size, block.length());
            int cut = block.lastIndexOf('\n', end);
            if (cut <= at) {
                cut = end;
            }
            parts.add(block.substring(at, cut));
            at = cut;
        }
        return parts;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String abbreviate(String s) {
        return s.length() <= 120 ? s : s.substring(0, 120) + "…";
    }
}
