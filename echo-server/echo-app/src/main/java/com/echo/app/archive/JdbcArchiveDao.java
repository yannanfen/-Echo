package com.echo.app.archive;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;

/** archive_record / recycle_bin 的 JDBC 实现。 */
public class JdbcArchiveDao implements ArchiveDao {

    private final JdbcTemplate jdbc;

    public JdbcArchiveDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void upsertRecord(String id, String meetingId, String path, String layout, long createdAtMs) {
        int updated = jdbc.update(
                "UPDATE archive_record SET id=?, path=?, layout=?, created_at=? WHERE meeting_id=?",
                id, path, layout, createdAtMs, meetingId);
        if (updated == 0) {
            jdbc.update("INSERT INTO archive_record (id, meeting_id, path, layout, created_at) VALUES (?,?,?,?,?)",
                    id, meetingId, path, layout, createdAtMs);
        }
    }

    @Override
    public Optional<ArchiveRow> findRecord(String meetingId) {
        List<ArchiveRow> rows = jdbc.query(
                "SELECT id, meeting_id, path, layout, created_at FROM archive_record WHERE meeting_id=?",
                (rs, i) -> new ArchiveRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getLong(5)),
                meetingId);
        return rows.stream().findFirst();
    }

    @Override
    public List<ArchiveRow> listRecords(int limit, int offset) {
        return jdbc.query(
                "SELECT a.id, a.meeting_id, a.path, a.layout, a.created_at, m.title "
                        + "FROM archive_record a LEFT JOIN meeting m ON m.id = a.meeting_id "
                        + "ORDER BY a.created_at DESC LIMIT ? OFFSET ?",
                (rs, i) -> new ArchiveRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getLong(5)),
                limit, offset);
    }

    @Override
    public int countRecords() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM archive_record", Integer.class);
        return n == null ? 0 : n;
    }

    @Override
    public void deleteRecord(String meetingId) {
        jdbc.update("DELETE FROM archive_record WHERE meeting_id=?", meetingId);
    }

    @Override
    public void insertRecycle(String id, String meetingId, String originPath, long deletedAtMs, long purgeAtMs) {
        int updated = jdbc.update(
                "UPDATE recycle_bin SET id=?, origin_path=?, deleted_at=?, purge_at=? WHERE meeting_id=?",
                id, originPath, deletedAtMs, purgeAtMs, meetingId);
        if (updated == 0) {
            jdbc.update("INSERT INTO recycle_bin (id, meeting_id, origin_path, deleted_at, purge_at) VALUES (?,?,?,?,?)",
                    id, meetingId, originPath, deletedAtMs, purgeAtMs);
        }
    }

    @Override
    public Optional<RecycleRow> findRecycle(String meetingId) {
        List<RecycleRow> rows = jdbc.query(
                "SELECT id, meeting_id, origin_path, deleted_at, purge_at FROM recycle_bin WHERE meeting_id=?",
                (rs, i) -> new RecycleRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getLong(4), rs.getLong(5)),
                meetingId);
        return rows.stream().findFirst();
    }

    @Override
    public List<RecycleRow> listRecycle(int limit) {
        return jdbc.query(
                "SELECT id, meeting_id, origin_path, deleted_at, purge_at FROM recycle_bin ORDER BY deleted_at DESC LIMIT ?",
                (rs, i) -> new RecycleRow(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getLong(4), rs.getLong(5)),
                limit);
    }

    @Override
    public void deleteRecycle(String meetingId) {
        jdbc.update("DELETE FROM recycle_bin WHERE meeting_id=?", meetingId);
    }
}
