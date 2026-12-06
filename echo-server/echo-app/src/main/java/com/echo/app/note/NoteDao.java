package com.echo.app.note;

import com.echo.port.model.Note;

import java.util.List;
import java.util.Optional;

/**
 * summary / action_item / note_chunk 三张表的唯一写入口（M4 拥有）。
 * M6 只读 note_chunk，不直接改它。
 */
public interface NoteDao {

    /** 一条笔记切片：2–3 句原文，带毫秒区间，M6 做检索时用它回溯。 */
    record NoteChunk(int idx, long startMs, long endMs, String text, List<String> segIds) {
    }

    Optional<Note> findByMeeting(String meetingId);

    /** 写笔记并让 version +1（首次写入为 1），返回新版本号。 */
    int save(String meetingId, Note note, String model);

    int versionOf(String meetingId);

    /** 全量替换切片（重算比增量合并简单，且切片是派生数据）。 */
    void replaceChunks(String meetingId, List<NoteChunk> chunks);

    List<NoteChunk> listChunks(String meetingId);

    int countChunks(String meetingId);
}
