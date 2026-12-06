package com.echo.testkit;

import com.echo.port.MeetingQueryPort;
import com.echo.port.model.MeetingMeta;
import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 内存版只读会议查询，供 M6 检索单测使用（不碰数据库）。 */
public class FakeMeetingQueryPort implements MeetingQueryPort {

    private final Map<String, MeetingMeta> metas = new HashMap<>();
    private final Map<String, List<Segment>> segments = new HashMap<>();

    public FakeMeetingQueryPort put(String meetingId, String title, long startedAtMs, long durationMs,
                                    List<Segment> segs) {
        metas.put(meetingId, new MeetingMeta(meetingId, title, startedAtMs, durationMs, 1));
        segments.put(meetingId, new ArrayList<>(segs));
        return this;
    }

    @Override
    public TranscriptView getTranscript(String meetingId) {
        return new TranscriptView(meetingId, segments.getOrDefault(meetingId, List.of()));
    }

    @Override
    public MeetingMeta getMeetingMeta(String meetingId) {
        return metas.get(meetingId);
    }

    @Override
    public List<Segment> listSegmentsBetween(String meetingId, long fromMs, long toMs) {
        List<Segment> result = new ArrayList<>();
        for (Segment s : segments.getOrDefault(meetingId, List.of())) {
            if (s.endMs() >= fromMs && s.startMs() <= toMs) {
                result.add(s);
            }
        }
        return result;
    }
}