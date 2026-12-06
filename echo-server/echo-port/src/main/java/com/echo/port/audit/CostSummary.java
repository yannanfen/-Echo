package com.echo.port.audit;

import java.util.Map;

/** 成本汇总：回答"这个月花了多少钱、哪个模型最贵"。 */
public record CostSummary(
        String day,
        double totalCost,
        long calls,
        long failures,
        Map<String, Double> costByModel) {

    public double failureRate() {
        return calls == 0 ? 0 : (double) failures / calls;
    }
}
