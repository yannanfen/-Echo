package com.echo.app.upload;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import javax.sql.DataSource;
import java.util.List;
import java.util.Optional;

/** upload_session 的 JDBC 实现。保存位图时整块写回（50 字节，代价可忽略）。 */
public class JdbcUploadSessionDao implements UploadSessionDao {

    private static final RowMapper<UploadSession> ROW = (rs, i) -> new UploadSession(
            rs.getString("id"),
            rs.getString("filename"),
            rs.getLong("size"),
            rs.getString("sha256"),
            rs.getInt("chunk_size"),
            rs.getInt("total_chunks"),
            rs.getBytes("received_mask"),
            rs.getLong("created_at"),
            rs.getLong("updated_at"));

    private final JdbcTemplate jdbc;

    public JdbcUploadSessionDao(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public Optional<UploadSession> findById(String id) {
        return jdbc.query("SELECT * FROM upload_session WHERE id = ?", ROW, id).stream().findFirst();
    }

    @Override
    public Optional<UploadSession> findOpenByFingerprint(String filename, long size) {
        return jdbc.query("SELECT * FROM upload_session WHERE filename = ? AND size = ?"
                        + " ORDER BY created_at DESC LIMIT 1", ROW, filename, size)
                .stream().findFirst();
    }

    @Override
    public void insert(UploadSession s) {
        jdbc.update("INSERT INTO upload_session (id, filename, size, sha256, chunk_size, total_chunks,"
                        + " received_mask, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?)",
                s.id(), s.filename(), s.size(), s.sha256(), s.chunkSize(), s.totalChunks(),
                s.receivedMask(), s.createdAtMs(), s.updatedAtMs());
    }

    @Override
    public void saveMask(String id, byte[] mask, long updatedAtMs) {
        jdbc.update("UPDATE upload_session SET received_mask = ?, updated_at = ? WHERE id = ?",
                mask, updatedAtMs, id);
    }

    @Override
    public List<UploadSession> listCreatedBefore(long cutoffMs) {
        return jdbc.query("SELECT * FROM upload_session WHERE created_at < ?", ROW, cutoffMs);
    }

    @Override
    public void delete(String id) {
        jdbc.update("DELETE FROM upload_session WHERE id = ?", id);
    }
}