package com.example.bpp.performance.internal.domain;

import com.example.bpp.shared.Precision;

/**
 * The six KPIs of {@code docs/02-domain-model.md} section 5, in the order of that table and of the
 * contract enum. KPI rows are returned in this order.
 */
public enum KpiCode {
    UTILIZATION(Precision.RATIO),
    NET_FREIGHT_PER_CEU(Precision.PER_UNIT),
    OPERATING_RESULT(Precision.USD_AMOUNT),
    RESULT_PER_DAY(Precision.PER_UNIT),
    TCE_PER_DAY(Precision.PER_UNIT),
    BUNKER_COST_PER_CEU(Precision.PER_UNIT);

    private final Precision precision;

    KpiCode(Precision precision) {
        this.precision = precision;
    }

    /** The decimals of the value. */
    public Precision precision() {
        return precision;
    }
}
