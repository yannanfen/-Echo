package com.echo.app.note;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.model.ActionItem;
import com.echo.port.model.Note;
import com.echo.port.model.NoteItem;

/** 笔记读写。人工编辑走 saveManual：版本号 +1，并标记为非降级。 */
public class NoteService {

    private final NoteDao noteDao;

    public NoteService(NoteDao noteDao) {
        this.noteDao = noteDao;
    }

    public Note get(String meetingId) {
        return noteDao.findByMeeting(meetingId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "还没有生成笔记：" + meetingId));
    }

    /** 前端编辑后整篇保存（摘要、要点、待办一起提交），返回新版本号。 */
    public Note saveManual(String meetingId, Note edited) {
        Note note = new Note(meetingId,
                edited.summary() == null ? "" : edited.summary(),
                edited.keyPoints(),
                edited.todos(),
                edited.version(),
                false,
                NotePrompts.VERSION);
        noteDao.save(meetingId, note, "manual");
        return get(meetingId);
    }

    /** 只改摘要的一处便捷入口，M4 前端「编辑摘要」用。 */
    public Note updateSummary(String meetingId, String summary) {
        Note current = get(meetingId);
        return saveManual(meetingId, new Note(meetingId, summary, current.keyPoints(), current.todos(),
                current.version(), false, current.promptVersion()));
    }

    static void requireText(String text, String field) {
        if (text == null || text.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, field + " 不能为空");
        }
    }

    static boolean hasEvidence(NoteItem item) {
        return item.evidence() != null && item.evidence().segmentId() != null
                && !item.evidence().segmentId().isBlank();
    }

    static boolean hasOwner(ActionItem todo) {
        return todo.owner() != null && !todo.owner().isBlank();
    }
}
