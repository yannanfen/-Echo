package com.echo.app.audit;

import com.echo.port.Clock;
import com.echo.port.audit.CostSummary;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/** 成本汇总的读侧：页面只要数字，不要自己拼 SQL。 */
public class CostService {

    private final JdbcAuditDao dao;
    private final Clock clock;

    public CostService(JdbcAuditDao dao, Clock clock) {
        this.dao = dao;
        this.clock = clock;
    }

    public CostSummary day(LocalDate date) {
        ZoneId zone = ZoneId.systemDefault();
        long from = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        long calls = dao.count(from, to, "LLM", null);
        long failures = dao.count(from, to, "LLM", false);
        Map<String, Double> byModel = new LinkedHashMap<>();
        double total = 0;
        for (Object[] row : dao.costByModel(from, to)) {
            double cost = (Double) row[1];
            byModel.put((String) row[0], cost);
            total += cost;
        }
        return new CostSummary(date.toString(), total, calls, failures, byModel);
    }

    public CostSummary today() {
        return day(Instant.ofEpochMilli(clock.nowMs()).atZone(ZoneId.systemDefault()).toLocalDate());
    }
}
