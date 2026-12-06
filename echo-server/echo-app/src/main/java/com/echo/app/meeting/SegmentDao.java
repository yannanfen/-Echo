package com.echo.app.meeting;

import com.echo.port.model.Segment;

import java.util.List;

/** transcript_segment 表的唯一写入口（M3 拥有）。 */
public interface SegmentDao {

    /** 断点续传靠它：已存在的 (meeting_id, seq) 直接跳过，不重算不覆盖。 */
    boolean insertIfAbsent(Segment segment);

    List<Segment> listByMeeting(String meetingId);

    List<Segment> listBetween(String meetingId, long fromMs, long toMs);

    int countByMeeting(String meetingId);

    void deleteByMeeting(String meetingId);
}