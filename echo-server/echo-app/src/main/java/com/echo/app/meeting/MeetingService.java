package com.echo.app.meeting;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.MeetingQueryPort;
import com.echo.port.model.Meeting;
import com.echo.port.model.TranscriptView;

import java.util.List;

/** 会议的读模型：列表、详情、转写。写操作都在 M3 的处理器里，这里不写库。 */
public class MeetingService {

    public record MeetingSummary(Meeting meeting, int segmentCount) {
    }

    private final MeetingDao meetingDao;
    private final SegmentDao segmentDao;
    private final MeetingQueryPort query;
    private final ProgressWriter progress;

    public MeetingService(MeetingDao meetingDao, SegmentDao segmentDao, MeetingQueryPort query,
                          ProgressWriter progress) {
        this.meetingDao = meetingDao;
        this.segmentDao = segmentDao;
        this.query = query;
        this.progress = progress;
    }

    public List<MeetingSummary> list(int limit, int offset) {
        return meetingDao.list(limit, offset).stream()
                .map(m -> new MeetingSummary(m, segmentDao.countByMeeting(m.id())))
                .toList();
    }

    public MeetingSummary get(String id) {
        Meeting m = meetingDao.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "会议不存在：" + id));
        return new MeetingSummary(m, segmentDao.countByMeeting(id));
    }

    public TranscriptView transcript(String id) {
        get(id);
        return query.getTranscript(id);
    }

    public ProgressWriter.Progress progress(String id) {
        return progress.last(id);
    }
}