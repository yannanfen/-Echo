package com.echo.port.model;

import java.util.List;

/** 一场会议的完整转写（按 seq 升序）。 */
public record TranscriptView(String meetingId, List<Segment> segments) {

    public TranscriptView {
        segments = segments == null ? List.of() : List.copyOf(segments);
    }

    public String plainText() {
        StringBuilder sb = new StringBuilder();
        for (Segment s : segments) {
            sb.append(s.text()).append('\n');
        }
        return sb.toString();
    }
}