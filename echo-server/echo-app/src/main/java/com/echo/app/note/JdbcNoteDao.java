package com.echo.app.note;

import com.echo.port.model.ActionItem;
import com.echo.port.model.Evidence;
import com.echo.port.model.Note;
import com.echo.port.model.NoteItem;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 笔记三张表的 JDBC 实现。SQLite 与 MySQL 共用同一段 SQL（都支持 ON CONFLICT 的 SQLite 除外）。 */
public class JdbcNoteDao implements NoteDao {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<Map<String, String>>> POINT_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;

    public JdbcNoteDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Note> findByMeeting(String meetingId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT summary_text, key_points, version, degraded, prompt_version "
                        + "FROM summary WHERE meeting_id = ?", meetingId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> row = rows.get(0);
        return Optional.of(new Note(
                meetingId,
                str(row.get("summary_text")),
                readPoints(str(row.get("key_points"))),
                readTodos(meetingId),
                ((Number) row.get("version")).intValue(),
                ((Number) row.get("degraded")).intValue() != 0,
                str(row.get("prompt_version"))));
    }

    @Override
    public int save(String meetingId, Note note, String model) {
        long now = System.currentTimeMillis();
        String pointsJson = writePoints(note.keyPoints());
        // 先 UPDATE 再 INSERT：SQLite 的 ON CONFLICT 与 MySQL 的 ON DUPLICATE KEY 写法不同，
        // 这样两套方言共用一条路径（笔记是单写者，不需要靠数据库加锁）。
        int updated = jdbc.update("""
                UPDATE summary SET status = 'READY', summary_text = ?, key_points = ?,
                       prompt_version = ?, model = ?, degraded = ?, version = version + 1, updated_at = ?
                WHERE meeting_id = ?
                """,
                note.summary(), pointsJson, note.promptVersion(), model,
                note.degraded() ? 1 : 0, now, meetingId);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO summary (meeting_id, status, summary_text, key_points, prompt_version,
                                         model, degraded, version, created_at, updated_at)
                    VALUES (?, 'READY', ?, ?, ?, ?, ?, 1, ?, ?)
                    """,
                    meetingId, note.summary(), pointsJson, note.promptVersion(), model,
                    note.degraded() ? 1 : 0, now, now);
        }
        jdbc.update("DELETE FROM action_item WHERE meeting_id = ?", meetingId);
        for (ActionItem todo : note.todos()) {
            Evidence ev = todo.evidence();
            jdbc.update("""
                    INSERT INTO action_item (id, meeting_id, text, owner, due_date, segment_id, start_ms, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    "todo-" + meetingId + "-" + Math.abs(todo.text().hashCode()),
                    meetingId, todo.text(), todo.owner(), todo.dueDate(),
                    ev == null ? null : ev.segmentId(),
                    ev == null ? null : ev.startMs(),
                    now);
        }
        return versionOf(meetingId);
    }

    @Override
    public int versionOf(String meetingId) {
        Integer v = jdbc.query("SELECT version FROM summary WHERE meeting_id = ?",
                rs -> rs.next() ? rs.getInt(1) : 1, meetingId);
        return v == null ? 1 : v;
    }

    @Override
    public void replaceChunks(String meetingId, List<NoteChunk> chunks) {
        jdbc.update("DELETE FROM note_chunk WHERE meeting_id = ?", meetingId);
        for (NoteChunk c : chunks) {
            jdbc.update("""
                    INSERT INTO note_chunk (id, meeting_id, idx, start_ms, end_ms, text, seg_ids)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    meetingId + "-c" + c.idx(), meetingId, c.idx(), c.startMs(), c.endMs(),
                    c.text(), writeSegIds(c.segIds()));
        }
    }

    @Override
    public List<NoteChunk> listChunks(String meetingId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT idx, start_ms, end_ms, text, seg_ids FROM note_chunk "
                        + "WHERE meeting_id = ? ORDER BY idx", meetingId);
        List<NoteChunk> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            out.add(new NoteChunk(
                    ((Number) row.get("idx")).intValue(),
                    ((Number) row.get("start_ms")).longValue(),
                    ((Number) row.get("end_ms")).longValue(),
                    str(row.get("text")),
                    readSegIds(str(row.get("seg_ids")))));
        }
        return out;
    }

    @Override
    public int countChunks(String meetingId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM note_chunk WHERE meeting_id = ?",
                Integer.class, meetingId);
        return n == null ? 0 : n;
    }

    private List<ActionItem> readTodos(String meetingId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT text, owner, due_date, segment_id, start_ms FROM action_item "
                        + "WHERE meeting_id = ? ORDER BY created_at", meetingId);
        List<ActionItem> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String segId = str(row.get("segment_id"));
            Object start = row.get("start_ms");
            Evidence ev = segId == null
                    ? null
                    : new Evidence(segId, start == null ? 0L : ((Number) start).longValue(), "");
            out.add(new ActionItem(str(row.get("text")), str(row.get("owner")), str(row.get("due_date")), ev));
        }
        return out;
    }

    private String writePoints(List<NoteItem> points) {
        List<Map<String, String>> raw = new ArrayList<>();
        for (NoteItem p : points) {
            raw.add(Map.of(
                    "text", p.text(),
                    "segmentId", p.evidence() == null ? "" : p.evidence().segmentId(),
                    "startMs", String.valueOf(p.evidence() == null ? 0L : p.evidence().startMs())));
        }
        try {
            return MAPPER.writeValueAsString(raw);
        } catch (JsonProcessingException e) {
            return "[]";
        }
    }

    private List<NoteItem> readPoints(String json) {
        if (json == null || json.isBlank() || "[]".equals(json)) {
            return List.of();
        }
        try {
            List<Map<String, String>> raw = MAPPER.readValue(json, POINT_TYPE);
            List<NoteItem> out = new ArrayList<>();
            for (Map<String, String> p : raw) {
                String text = p.getOrDefault("text", "");
                String segId = p.getOrDefault("segmentId", "");
                long start = Long.parseLong(p.getOrDefault("startMs", "0"));
                out.add(new NoteItem(text, new Evidence(segId, start, "")));
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private String writeSegIds(List<String> ids) {
        try {
            return MAPPER.writeValueAsString(ids);
        } catch (JsonProcessingException e) {
            return "[]";
        }
    }

    private List<String> readSegIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return MAPPER.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
