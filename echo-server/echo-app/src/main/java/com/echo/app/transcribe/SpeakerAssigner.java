package com.echo.app.transcribe;

import com.echo.port.model.SpeakerTurn;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按"重叠时长占比"给段落归属说话人：某人的发言占这段 60% 以上才认，
 * 否则宁可留空，也不猜（猜错比不标更糟）。
 */
public final class SpeakerAssigner {

    private static final double MIN_RATIO = 0.6;

    private SpeakerAssigner() {
    }

    public static String assign(long startMs, long endMs, List<SpeakerTurn> turns) {
        if (turns == null || turns.isEmpty() || endMs <= startMs) {
            return null;
        }
        Map<String, Long> overlap = new HashMap<>();
        for (SpeakerTurn t : turns) {
            long from = Math.max(startMs, t.startMs());
            long to = Math.min(endMs, t.endMs());
            if (to > from && t.speaker() != null && !t.speaker().isBlank()) {
                overlap.merge(t.speaker(), to - from, Long::sum);
            }
        }
        long span = endMs - startMs;
        return overlap.entrySet().stream()
                .filter(e -> e.getValue() >= span * MIN_RATIO)
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
    }
}