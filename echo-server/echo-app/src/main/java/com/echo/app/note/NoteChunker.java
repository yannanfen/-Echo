package com.echo.app.note;

import com.echo.port.model.Segment;

import java.util.ArrayList;
import java.util.List;

/**
 * 把转写切成检索用的窗口：默认 3 段一窗、步长 2（相邻窗共享 1 段），
 * 这样一句话被切断时，前后两个窗口至少有一个是完整的。
 */
public final class NoteChunker {

    public static final int DEFAULT_WINDOW = 3;
    public static final int DEFAULT_STRIDE = 2;

    private NoteChunker() {
    }

    public static List<NoteDao.NoteChunk> chunk(List<Segment> segments) {
        return chunk(segments, DEFAULT_WINDOW, DEFAULT_STRIDE);
    }

    public static List<NoteDao.NoteChunk> chunk(List<Segment> segments, int window, int stride) {
        if (segments == null || segments.isEmpty()) {
            return List.of();
        }
        if (window <= 0 || stride <= 0) {
            throw new IllegalArgumentException("window/stride 必须为正数");
        }
        List<NoteDao.NoteChunk> chunks = new ArrayList<>();
        int idx = 0;
        for (int start = 0; start < segments.size(); start += stride) {
            int end = Math.min(start + window, segments.size());
            List<Segment> slice = segments.subList(start, end);
            StringBuilder text = new StringBuilder();
            List<String> ids = new ArrayList<>();
            for (Segment s : slice) {
                if (s.text() == null || s.text().isBlank()) {
                    continue;
                }
                if (!text.isEmpty()) {
                    text.append(' ');
                }
                text.append(s.text().trim());
                ids.add(s.id());
            }
            if (ids.isEmpty()) {
                continue;
            }
            chunks.add(new NoteDao.NoteChunk(
                    idx++,
                    slice.get(0).startMs(),
                    slice.get(slice.size() - 1).endMs(),
                    text.toString(),
                    List.copyOf(ids)));
            if (end == segments.size()) {
                break;
            }
        }
        return chunks;
    }
}
