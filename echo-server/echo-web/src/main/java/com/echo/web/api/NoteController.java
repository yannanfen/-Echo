package com.echo.web.api;

import com.echo.app.note.NoteService;
import com.echo.common.ApiResponse;
import com.echo.port.model.ActionItem;
import com.echo.port.model.Evidence;
import com.echo.port.model.Note;
import com.echo.port.model.NoteItem;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/meetings")
public class NoteController {

    /** 前端提交的形状：只带 segId，startMs 由后端按原文补全，避免前端传错。 */
    public record PointEdit(String text, String segmentId) {
    }

    public record TodoEdit(String text, String owner, String dueDate, String segmentId) {
    }

    public record NoteEdit(String summary, List<PointEdit> keyPoints, List<TodoEdit> todos) {
    }

    private final NoteService service;

    public NoteController(NoteService service) {
        this.service = service;
    }

    @GetMapping("/{id}/note")
    public ApiResponse<Note> get(@PathVariable String id) {
        return ApiResponse.ok(service.get(id));
    }

    @PutMapping("/{id}/note")
    public ApiResponse<Note> save(@PathVariable String id, @RequestBody NoteEdit edit) {
        List<NoteItem> points = new ArrayList<>();
        if (edit.keyPoints() != null) {
            for (PointEdit p : edit.keyPoints()) {
                points.add(new NoteItem(p.text(), new Evidence(blank(p.segmentId()), 0L, "")));
            }
        }
        List<ActionItem> todos = new ArrayList<>();
        if (edit.todos() != null) {
            for (TodoEdit t : edit.todos()) {
                todos.add(new ActionItem(t.text(), nullIfBlank(t.owner()), nullIfBlank(t.dueDate()),
                        new Evidence(blank(t.segmentId()), 0L, "")));
            }
        }
        Note note = new Note(id, edit.summary() == null ? "" : edit.summary(), points, todos, 0, false, null);
        return ApiResponse.ok(service.saveManual(id, note));
    }

    private static String blank(String s) {
        return s == null ? "" : s;
    }

    private static String nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
