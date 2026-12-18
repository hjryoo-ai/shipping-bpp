package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.CostClass;
import com.example.bpp.shared.Precision;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * The KPIs of {@code docs/02-domain-model.md} section 5 from account totals. Pure, no Spring. The same
 * function serves plan and actual values.
 *
 * <ul>
 *   <li>The totals given are summed per account first, so the KPIs of a scope (one trade, or all trades)
 *       come from the account totals of that scope, never from an average of ratios (INV-K2).
 *   <li>An account that is not given counts as zero, as the missing side of a variance row does.
 *   <li>A KPI whose denominator is zero is {@code null}, never an exception (INV-K1). Each division is
 *       rounded once, {@code HALF_UP}, to the KPI's precision.
 * </ul>
 */
final class KpiCalculator {

    static final String FREIGHT_REVENUE = "REV_FREIGHT";
    static final String BUNKER_COST = "COST_BUNKER";

    private KpiCalculator() {}

    /** The six KPIs in {@link KpiCode} order. */
    static List<KpiValue> calculate(Collection<AccountTotal> totals) {
        BigDecimal volume = BigDecimal.ZERO;
        BigDecimal capacity = BigDecimal.ZERO;
        BigDecimal days = BigDecimal.ZERO;
        BigDecimal freight = BigDecimal.ZERO;
        BigDecimal revenue = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        BigDecimal voyageCost = BigDecimal.ZERO;
        BigDecimal bunker = BigDecimal.ZERO;
        for (AccountTotal total : totals) {
            AccountView account = total.account();
            BigDecimal value = total.value().number();
            switch (account.type()) {
                case VOLUME -> volume = volume.add(value);
                case CAPACITY -> capacity = capacity.add(value);
                case DAYS -> days = days.add(value);
                case REVENUE -> {
                    revenue = revenue.add(value);
                    if (account.code().equals(FREIGHT_REVENUE)) {
                        freight = freight.add(value);
                    }
                }
                case COST -> {
                    cost = cost.add(value);
                    if (account.costClass() == CostClass.VOYAGE) {
                        voyageCost = voyageCost.add(value);
                    }
                    if (account.code().equals(BUNKER_COST)) {
                        bunker = bunker.add(value);
                    }
                }
            }
        }
        BigDecimal operatingResult = revenue.subtract(cost);
        return List.of(
                new KpiValue(KpiCode.UTILIZATION, divide(KpiCode.UTILIZATION, volume, capacity)),
                new KpiValue(KpiCode.NET_FREIGHT_PER_CEU, divide(KpiCode.NET_FREIGHT_PER_CEU, freight, volume)),
                new KpiValue(KpiCode.OPERATING_RESULT, KpiCode.OPERATING_RESULT.precision().round(operatingResult)),
                new KpiValue(KpiCode.RESULT_PER_DAY, divide(KpiCode.RESULT_PER_DAY, operatingResult, days)),
                new KpiValue(KpiCode.TCE_PER_DAY, divide(KpiCode.TCE_PER_DAY, revenue.subtract(voyageCost), days)),
                new KpiValue(KpiCode.BUNKER_COST_PER_CEU, divide(KpiCode.BUNKER_COST_PER_CEU, bunker, volume)));
    }

    private static BigDecimal divide(KpiCode code, BigDecimal dividend, BigDecimal divisor) {
        Precision precision = code.precision();
        return precision.divide(dividend, divisor).orElse(null);
    }
}
