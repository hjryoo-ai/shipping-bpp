package com.example.bpp.performance.internal.domain;

import com.example.bpp.shared.Period;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * KPI lines from variance lines: one {@link KpiCalculator} run per month and scope and side. The month
 * end close (M5) stores {@link #perTrade} and {@link #allTrades} of a month in {@code close_kpi}.
 *
 * <p>A month and scope without variance lines has no KPI lines.
 */
final class KpiAggregation {

    private KpiAggregation() {}

    /** Per month and trade, in the order of the variance lines (month, trade code), then {@link KpiCode} order. */
    static List<KpiLine> perTrade(List<VarianceLine> lines) {
        Map<Scope, List<VarianceLine>> groups = new LinkedHashMap<>();
        for (VarianceLine line : lines) {
            groups.computeIfAbsent(new Scope(line.period(), line.tradeId(), line.tradeCode()), _ -> new ArrayList<>()).add(line);
        }
        return lines(groups);
    }

    /** Per month for all trades combined (INV-K2): {@code tradeId} and {@code tradeCode} are {@code null}. */
    static List<KpiLine> allTrades(List<VarianceLine> lines) {
        Map<Scope, List<VarianceLine>> groups = new LinkedHashMap<>();
        for (VarianceLine line : lines) {
            groups.computeIfAbsent(new Scope(line.period(), null, null), _ -> new ArrayList<>()).add(line);
        }
        return lines(groups);
    }

    private static List<KpiLine> lines(Map<Scope, List<VarianceLine>> groups) {
        List<KpiLine> result = new ArrayList<>();
        groups.forEach((scope, group) -> {
            List<KpiValue> plan = KpiCalculator.calculate(
                    group.stream().map(line -> new AccountTotal(line.account(), line.planValue())).toList());
            List<KpiValue> actual = KpiCalculator.calculate(
                    group.stream().map(line -> new AccountTotal(line.account(), line.actualValue())).toList());
            for (int i = 0; i < plan.size(); i++) {
                result.add(new KpiLine(scope.period(), scope.tradeId(), scope.tradeCode(), plan.get(i).code(),
                        plan.get(i).value(), actual.get(i).value()));
            }
        });
        return List.copyOf(result);
    }

    private record Scope(Period period, Long tradeId, String tradeCode) {}
}
