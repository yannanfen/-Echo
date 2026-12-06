package com.echo.app.meeting;

import com.echo.port.model.Meeting;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;

public class JdbcMeetingDao implements MeetingDao {

    private static final RowMapper<Meeting> MAPPER = (rs, i) -> new Meeting(
            rs.getString("id"),
            rs.getString("asset_id"),
            rs.getString("title"),
            rs.getString("status"),
            rs.getLong("started_at"),
            rs.getLong("created_at"));

    private final JdbcTemplate jdbc;

    public JdbcMeetingDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Meeting> findById(String id) {
        return jdbc.query("SELECT * FROM meeting WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    @Override
    public Optional<Meeting> findByAssetId(String assetId) {
        return jdbc.query("SELECT * FROM meeting WHERE asset_id = ? LIMIT 1", MAPPER, assetId)
                .stream().findFirst();
    }

    @Override
    public void insert(Meeting m) {
        jdbc.update("""
                INSERT INTO meeting (id, asset_id, title, status, started_at, duration_ms, participants, created_at)
                VALUES (?, ?, ?, ?, ?, 0, 0, ?)
                """, m.id(), m.assetId(), m.title(), m.status(), m.startedAtMs(), m.createdAtMs());
    }

    @Override
    public void updateStatus(String id, String status) {
        jdbc.update("UPDATE meeting SET status = ? WHERE id = ?", status, id);
    }

    @Override
    public void updateDuration(String id, long durationMs) {
        jdbc.update("UPDATE meeting SET duration_ms = ? WHERE id = ?", durationMs, id);
    }

    @Override
    public long durationMs(String id) {
        Long v = jdbc.queryForObject("SELECT duration_ms FROM meeting WHERE id = ?", Long.class, id);
        return v == null ? 0L : v;
    }

    @Override
    public void updateParticipants(String id, int participants) {
        jdbc.update("UPDATE meeting SET participants = ? WHERE id = ?", participants, id);
    }

    @Override
    public List<Meeting> list(int limit, int offset) {
        return jdbc.query("SELECT * FROM meeting ORDER BY started_at DESC LIMIT ? OFFSET ?",
                MAPPER, limit, offset);
    }

    @Override
    public int count() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM meeting", Integer.class);
        return n == null ? 0 : n;
    }
}