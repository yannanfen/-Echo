package com.echo.app.archive;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/** archive_rule 的读写。规则很少，全量加载即可。 */
public class JdbcArchiveRuleDao implements ArchiveRuleDao {

    private final JdbcTemplate jdbc;

    public JdbcArchiveRuleDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ArchiveRule> listAll() {
        return jdbc.query(
                "SELECT id, name, priority, match_kind, match_value, dir_template, enabled "
                        + "FROM archive_rule ORDER BY priority",
                (rs, i) -> new ArchiveRule(rs.getString(1), rs.getString(2), rs.getInt(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7) == 1));
    }

    @Override
    public void insert(ArchiveRule rule) {
        jdbc.update("INSERT INTO archive_rule (id, name, priority, match_kind, match_value, dir_template, enabled, created_at) "
                        + "VALUES (?,?,?,?,?,?,?,?)",
                rule.id(), rule.name(), rule.priority(), rule.matchKind(), rule.matchValue(),
                rule.dirTemplate(), rule.enabled() ? 1 : 0, System.currentTimeMillis());
    }

    @Override
    public void deleteAll() {
        jdbc.update("DELETE FROM archive_rule");
    }
}
