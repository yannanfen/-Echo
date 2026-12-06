package com.echo.app.model;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;

/**
 * 预算闸门：按天累计云端花费，超了就只允许本地提供方。
 *
 * 为什么要在"选模型"之前拦：等调用完再记账，钱已经花出去了；
 * 这里用"预估成本 + 事后记账"两步，预估按 1k 输入 token 算，宁可保守。
 */
public class BudgetGuard {

    private final JdbcTemplate jdbc;
    private final double dailyLimitCny;

    public BudgetGuard(JdbcTemplate jdbc, double dailyLimitCny) {
        this.jdbc = jdbc;
        this.dailyLimitCny = dailyLimitCny;
    }

    public double dailyLimitCny() {
        return dailyLimitCny;
    }

    public double spentTodayCny() {
        today(); // 保证表里有今天这行
        Double spent = jdbc.query(
                "SELECT COALESCE(SUM(cost), 0) FROM cost_daily WHERE day = ? AND kind = 'CLOUD'",
                rs -> rs.next() ? rs.getDouble(1) : 0.0, LocalDate.now().toString());
        return spent == null ? 0 : spent;
    }

    /** 云端还能不能调：日预算 0 表示完全禁止云端。 */
    public boolean cloudAllowed() {
        if (dailyLimitCny <= 0) {
            return false;
        }
        return spentTodayCny() < dailyLimitCny;
    }

    public void recordCloudCall(double costCny) {
        String day = today();
        jdbc.update("UPDATE cost_daily SET cost = cost + ?, calls = calls + 1 WHERE day = ? AND kind = 'CLOUD'",
                costCny, day);
    }

    private String today() {
        String day = LocalDate.now().toString();
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM cost_daily WHERE day = ? AND kind = 'CLOUD'",
                Integer.class, day);
        if (exists == null || exists == 0) {
            try {
                jdbc.update("INSERT INTO cost_daily (day, kind, cost, calls) VALUES (?, 'CLOUD', 0, 0)", day);
            } catch (RuntimeException ignored) {
                // 并发插入撞主键就算了，另一条已经建好
            }
        }
        return day;
    }
}
