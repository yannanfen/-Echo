package com.echo.port.model;

import java.util.List;

/** 一场会议的笔记。degraded=true 表示 LLM 失败、只保留纯文本摘要。 */
public record Note(
        String meetingId,
        String summary,
        List<NoteItem> keyPoints,
        List<ActionItem> todos,
        int version,
        boolean degraded,
        String promptVersion) {

    public Note {
        keyPoints = keyPoints == null ? List.of() : List.copyOf(keyPoints);
        todos = todos == null ? List.of() : List.copyOf(todos);
    }
}