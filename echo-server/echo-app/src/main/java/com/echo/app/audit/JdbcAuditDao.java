package com.echo.app.audit;

import com.echo.port.audit.AuditEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** audit_log 的读写。写入走批量，读取只给页面用。 */
public class JdbcAuditDao {

    private static final RowMapper<AuditEvent> MAPPER = JdbcAuditDao::map;

    private final JdbcTemplate jdbc;

    public JdbcAuditDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static AuditEvent map(ResultSet rs, int rowNum) throws SQLException {
        return new AuditEvent(
                rs.getString("id"),
                rs.getString("action"),
                rs.getString("target_id"),
                rs.getString("provider"),
                rs.getString("model"),
                rs.getInt("in_tokens"),
                rs.getInt("out_tokens"),
                rs.getDouble("cost"),
                rs.getLong("latency_ms"),
                rs.getInt("ok") != 0,
                rs.getString("error"),
                rs.getString("trace_id"),
                rs.getLong("created_at"));
    }

    public void insertBatch(List<AuditEvent> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("INSERT INTO audit_log (id, action, target_id, provider, model, in_tokens, out_tokens, "
                        + "cost, latency_ms, ok, error, trace_id, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                events, events.size(), (ps, e) -> {
                    ps.setString(1, e.id());
                    ps.setString(2, e.action());
                    ps.setString(3, e.targetId());
                    ps.setString(4, e.provider());
                    ps.setString(5, e.model());
                    ps.setInt(6, e.inTokens());
                    ps.setInt(7, e.outTokens());
                    ps.setDouble(8, e.cost());
                    ps.setLong(9, e.latencyMs());
                    ps.setInt(10, e.ok() ? 1 : 0);
                    ps.setString(11, e.error());
                    ps.setString(12, e.traceId());
                    ps.setLong(13, e.createdAtMs());
                });
    }

    public List<AuditEvent> query(Long fromMs, Long toMs, String action, Boolean ok, int offset, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM audit_log WHERE 1=1");
        List<Object> args = new java.util.ArrayList<>();
        if (fromMs != null) {
            sql.append(" AND created_at >= ?");
            args.add(fromMs);
        }
        if (toMs != null) {
            sql.append(" AND created_at < ?");
            args.add(toMs);
        }
        if (action != null && !action.isBlank()) {
            sql.append(" AND action = ?");
            args.add(action);
        }
        if (ok != null) {
            sql.append(" AND ok = ?");
            args.add(ok ? 1 : 0);
        }
        sql.append(" ORDER BY created_at DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    public long count(Long fromMs, Long toMs, String action, Boolean ok) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM audit_log WHERE 1=1");
        List<Object> args = new java.util.ArrayList<>();
        if (fromMs != null) {
            sql.append(" AND created_at >= ?");
            args.add(fromMs);
        }
        if (toMs != null) {
            sql.append(" AND created_at < ?");
            args.add(toMs);
        }
        if (action != null && !action.isBlank()) {
            sql.append(" AND action = ?");
            args.add(action);
        }
        if (ok != null) {
            sql.append(" AND ok = ?");
            args.add(ok ? 1 : 0);
        }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0 : n;
    }

    /** 按天的模型成本汇总（空 model 视为作业事件，不计入模型分布）。 */
    public List<Object[]> costByModel(long fromMs, long toMs) {
        return jdbc.query("SELECT COALESCE(model, '(本地/未记录)') AS m, SUM(cost), COUNT(*) "
                        + "FROM audit_log WHERE created_at >= ? AND created_at < ? AND action = 'LLM' "
                        + "GROUP BY m ORDER BY SUM(cost) DESC",
                (rs, i) -> new Object[]{rs.getString(1), rs.getDouble(2), rs.getLong(3)},
                fromMs, toMs);
    }

    public int deleteBefore(long cutoffMs) {
        return jdbc.update("DELETE FROM audit_log WHERE created_at < ?", cutoffMs);
    }

    public long countAll() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Long.class);
        return n == null ? 0 : n;
    }
}
