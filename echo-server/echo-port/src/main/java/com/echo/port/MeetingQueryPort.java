package com.echo.port;

import com.echo.port.model.MeetingMeta;
import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;

import java.util.List;

/**
 * 会议只读查询端口——M4（笔记）和 M6（检索）拿转写内容的唯一入口。
 * 有了它，这两个模块的测试可以直接注入 FixedMeetingQuery，不需要数据库。
 */
public interface MeetingQueryPort {
    TranscriptView getTranscript(String meetingId);

    MeetingMeta getMeetingMeta(String meetingId);

    List<Segment> listSegmentsBetween(String meetingId, long fromMs, long toMs);
}