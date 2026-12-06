package com.echo.app.meeting;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

public class JdbcSpeakerDao implements SpeakerDao {

    private final JdbcTemplate jdbc;

    public JdbcSpeakerDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void ensure(String id, String meetingId, String label) {
        jdbc.update("""
                INSERT INTO speaker (id, meeting_id, label, display_name, color)
                VALUES (?, ?, ?, NULL, NULL)
                ON CONFLICT (meeting_id, label) DO NOTHING
                """, id, meetingId, label);
    }

    @Override
    public List<String> labels(String meetingId) {
        return jdbc.queryForList("SELECT label FROM speaker WHERE meeting_id = ? ORDER BY label",
                String.class, meetingId);
    }
}