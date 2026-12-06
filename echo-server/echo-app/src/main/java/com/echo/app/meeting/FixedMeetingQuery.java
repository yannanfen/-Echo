package com.echo.app.meeting;

import com.echo.port.MeetingQueryPort;
import com.echo.port.model.Meeting;
import com.echo.port.model.MeetingMeta;
import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;
import com.echo.common.ErrorCode;
import com.echo.common.BusinessException;

import java.util.List;

/**
 * MeetingQueryPort 的数据库实现。M4 / M6 只能通过这个端口读转写，
 * 直接注入 SegmentDao 属于越界（ArchUnit 会拦）。
 */
public class FixedMeetingQuery implements MeetingQueryPort {

    private final MeetingDao meetingDao;
    private final SegmentDao segmentDao;

    public FixedMeetingQuery(MeetingDao meetingDao, SegmentDao segmentDao) {
        this.meetingDao = meetingDao;
        this.segmentDao = segmentDao;
    }

    @Override
    public TranscriptView getTranscript(String meetingId) {
        return new TranscriptView(meetingId, segmentDao.listByMeeting(meetingId));
    }

    @Override
    public MeetingMeta getMeetingMeta(String meetingId) {
        Meeting m = meetingDao.findById(meetingId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "会议不存在：" + meetingId));
        Integer participants = segmentDao.listByMeeting(meetingId).stream()
                .map(Segment::speaker).filter(s -> s != null && !s.isBlank())
                .distinct().toList().size();
        return new MeetingMeta(m.id(), m.title(), m.startedAtMs(), meetingDao.durationMs(m.id()), participants);
    }

    @Override
    public List<Segment> listSegmentsBetween(String meetingId, long fromMs, long toMs) {
        return segmentDao.listBetween(meetingId, fromMs, toMs);
    }
}