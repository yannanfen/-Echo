package com.echo.app.search;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** SQLite / MySQL 共用的实现：只用了标准 SQL 与 batchUpdate。 */
public class JdbcSearchDao implements SearchDao {

    private final JdbcTemplate jdbc;

    public JdbcSearchDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void upsertDoc(Doc doc) {
        int updated = jdbc.update("UPDATE search_doc SET meeting_id=?, seg_start=?, seg_end=?, text=?, ts_start=?, ts_end=? WHERE chunk_id=?",
                doc.meetingId(), doc.segStart(), doc.segEnd(), doc.text(), doc.tsStartMs(), doc.tsEndMs(), doc.chunkId());
        if (updated == 0) {
            jdbc.update("INSERT INTO search_doc (chunk_id, meeting_id, seg_start, seg_end, text, ts_start, ts_end, hidden) VALUES (?,?,?,?,?,?,?,0)",
                    doc.chunkId(), doc.meetingId(), doc.segStart(), doc.segEnd(), doc.text(), doc.tsStartMs(), doc.tsEndMs());
        }
    }

    @Override
    public void deleteByMeeting(String meetingId) {
        jdbc.update("DELETE FROM search_token WHERE chunk_id IN (SELECT chunk_id FROM search_doc WHERE meeting_id=?)", meetingId);
        jdbc.update("DELETE FROM embedding WHERE chunk_id IN (SELECT chunk_id FROM search_doc WHERE meeting_id=?)", meetingId);
        jdbc.update("DELETE FROM search_doc WHERE meeting_id=?", meetingId);
    }

    @Override
    public void insertPostings(String chunkId, Map<String, Integer> tf) {
        if (tf.isEmpty()) {
            return;
        }
        List<Object[]> rows = new ArrayList<>(tf.size());
        for (Map.Entry<String, Integer> e : tf.entrySet()) {
            rows.add(new Object[]{e.getKey(), chunkId, e.getValue()});
        }
        jdbc.batchUpdate("INSERT INTO search_token (token, chunk_id, tf) VALUES (?,?,?)", rows);
    }

    @Override
    public int df(String token) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM search_token WHERE token = ?", Integer.class, token);
        return n == null ? 0 : n;
    }

    @Override
    public int countDocs() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM search_doc", Integer.class);
        return n == null ? 0 : n;
    }

    @Override
    public int countPostings() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM search_token", Integer.class);
        return n == null ? 0 : n;
    }

    @Override
    public List<Posting> postings(List<String> tokens, int maxRows) {
        if (tokens.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", tokens.stream().map(t -> "?").toList());
        String sql = "SELECT chunk_id, token, tf FROM search_token WHERE token IN (" + placeholders + ") LIMIT ?";
        Object[] args = new Object[tokens.size() + 1];
        for (int i = 0; i < tokens.size(); i++) {
            args[i] = tokens.get(i);
        }
        args[tokens.size()] = maxRows;
        List<Posting> out = new ArrayList<>();
        jdbc.query(sql, rs -> {
            out.add(new Posting(rs.getString("chunk_id"), rs.getString("token"), rs.getInt("tf")));
        }, args);
        return out;
    }

    @Override
    public List<Doc> findByIds(List<String> chunkIds) {
        List<Doc> out = new ArrayList<>();
        if (chunkIds.isEmpty()) {
            return out;
        }
        Map<String, Doc> byId = new HashMap<>();
        for (int from = 0; from < chunkIds.size(); from += 500) {
            List<String> batch = chunkIds.subList(from, Math.min(from + 500, chunkIds.size()));
            String placeholders = String.join(",", batch.stream().map(t -> "?").toList());
            jdbc.query("SELECT chunk_id, meeting_id, seg_start, seg_end, text, ts_start, ts_end FROM search_doc WHERE chunk_id IN (" + placeholders + ")",
                    rs -> {
                        Doc doc = new Doc(rs.getString("chunk_id"), rs.getString("meeting_id"), rs.getInt("seg_start"),
                                rs.getInt("seg_end"), rs.getString("text"), rs.getLong("ts_start"), rs.getLong("ts_end"));
                        byId.put(doc.chunkId(), doc);
                    }, batch.toArray());
        }
        for (String id : chunkIds) {
            Doc doc = byId.get(id);
            if (doc != null) {
                out.add(doc);
            }
        }
        return out;
    }

    @Override
    public List<Doc> likeSearch(String keyword, int limit) {
        List<Doc> out = new ArrayList<>();
        jdbc.query("SELECT chunk_id, meeting_id, seg_start, seg_end, text, ts_start, ts_end FROM search_doc WHERE text LIKE ? ORDER BY ts_start DESC LIMIT ?",
                rs -> {
                    out.add(new Doc(rs.getString("chunk_id"), rs.getString("meeting_id"), rs.getInt("seg_start"),
                            rs.getInt("seg_end"), rs.getString("text"), rs.getLong("ts_start"), rs.getLong("ts_end")));
                }, "%" + keyword + "%", limit);
        return out;
    }

    @Override
    public List<Doc> docsBetween(long fromMs, long toMs, int limit) {
        List<Doc> out = new ArrayList<>();
        jdbc.query("SELECT chunk_id, meeting_id, seg_start, seg_end, text, ts_start, ts_end FROM search_doc WHERE ts_start >= ? AND ts_end <= ? ORDER BY ts_start DESC LIMIT ?",
                rs -> {
                    out.add(new Doc(rs.getString("chunk_id"), rs.getString("meeting_id"), rs.getInt("seg_start"),
                            rs.getInt("seg_end"), rs.getString("text"), rs.getLong("ts_start"), rs.getLong("ts_end")));
                }, fromMs, toMs, limit);
        return out;
    }

    @Override
    public Optional<byte[]> loadVector(String chunkId) {
        List<byte[]> rows = jdbc.query("SELECT vector FROM embedding WHERE chunk_id=?",
                (rs, i) -> rs.getBytes("vector"), chunkId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public void saveVector(String chunkId, int dim, byte[] vector) {
        int updated = jdbc.update("UPDATE embedding SET dim=?, vector=? WHERE chunk_id=?", dim, vector, chunkId);
        if (updated == 0) {
            jdbc.update("INSERT INTO embedding (chunk_id, dim, vector) VALUES (?,?,?)", chunkId, dim, vector);
        }
    }

    @Override
    public void deleteVectorsByMeeting(String meetingId) {
        jdbc.update("DELETE FROM embedding WHERE chunk_id IN (SELECT chunk_id FROM search_doc WHERE meeting_id=?)", meetingId);
    }

    @Override
    public List<String> chunkIdsOf(String meetingId) {
        return jdbc.queryForList("SELECT chunk_id FROM search_doc WHERE meeting_id=?", String.class, meetingId);
    }
}
