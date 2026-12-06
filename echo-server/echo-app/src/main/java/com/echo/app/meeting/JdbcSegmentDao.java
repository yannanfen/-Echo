package com.echo.app.meeting;

import com.echo.port.model.Segment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

public class JdbcSegmentDao implements SegmentDao {

    private static final RowMapper<Segment> MAPPER = (rs, i) -> new Segment(
            rs.getString("id"),
            rs.getString("meeting_id"),
            rs.getInt("seq"),
            rs.getLong("start_ms"),
            rs.getLong("end_ms"),
            rs.getString("text"),
            rs.getString("speaker"),
            rs.getDouble("confidence"));

    private final JdbcTemplate jdbc;

    public JdbcSegmentDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(Segment s) {
        return jdbc.update("""
                INSERT INTO transcript_segment (id, meeting_id, seq, start_ms, end_ms, text, speaker, confidence)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (meeting_id, seq) DO NOTHING
                """, s.id(), s.meetingId(), s.seq(), s.startMs(), s.endMs(), s.text(), s.speaker(),
                s.confidence()) > 0;
    }

    @Override
    public List<Segment> listByMeeting(String meetingId) {
        return jdbc.query("SELECT * FROM transcript_segment WHERE meeting_id = ? ORDER BY seq",
                MAPPER, meetingId);
    }

    @Override
    public List<Segment> listBetween(String meetingId, long fromMs, long toMs) {
        return jdbc.query("""
                SELECT * FROM transcript_segment
                WHERE meeting_id = ? AND end_ms > ? AND start_ms < ?
                ORDER BY seq
                """, MAPPER, meetingId, fromMs, toMs);
    }

    @Override
    public int countByMeeting(String meetingId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM transcript_segment WHERE meeting_id = ?", Integer.class, meetingId);
        return n == null ? 0 : n;
    }

    @Override
    public void deleteByMeeting(String meetingId) {
        jdbc.update("DELETE FROM transcript_segment WHERE meeting_id = ?", meetingId);
    }
}