package com.echo.app.upload;

import com.echo.port.model.MediaAsset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import javax.sql.DataSource;
import java.util.Optional;

/** media_asset 的 JDBC 实现。sha256 上的唯一索引是幂等上传的最后一道保险。 */
public class JdbcMediaAssetDao implements MediaAssetDao {

    private static final RowMapper<MediaAsset> ROW = (rs, i) -> new MediaAsset(
            rs.getString("id"),
            rs.getString("sha256"),
            rs.getString("filename"),
            rs.getLong("size"),
            rs.getLong("duration_ms"),
            rs.getString("status"),
            rs.getLong("created_at"));

    private final JdbcTemplate jdbc;

    public JdbcMediaAssetDao(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public Optional<MediaAsset> findBySha256(String sha256) {
        return jdbc.query("SELECT * FROM media_asset WHERE sha256 = ?", ROW, sha256).stream().findFirst();
    }

    @Override
    public Optional<MediaAsset> findById(String id) {
        return jdbc.query("SELECT * FROM media_asset WHERE id = ?", ROW, id).stream().findFirst();
    }

    @Override
    public void insert(MediaAsset a) {
        jdbc.update("INSERT INTO media_asset (id, sha256, filename, size, duration_ms, path, status, created_at)"
                        + " VALUES (?,?,?,?,?,?,?,?)",
                a.id(), a.sha256(), a.originalName(), a.sizeBytes(), a.durationMs(),
                a.sha256(), a.status(), a.createdAtMs());
    }

    @Override
    public void updateStatus(String id, String status) {
        jdbc.update("UPDATE media_asset SET status = ? WHERE id = ?", status, id);
    }
}