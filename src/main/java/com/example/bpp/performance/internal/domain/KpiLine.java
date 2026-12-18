package com.example.bpp.performance.internal.domain;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * One KPI of one month and scope, plan and actual side by side.
 *
 * @param tradeId {@code null} for all trades combined
 * @param tradeCode {@code null} for all trades combined
 * @param planValue {@code null} when undefined (INV-K1)
 * @param actualValue {@code null} when undefined (INV-K1)
 */
public record KpiLine(Period period, Long tradeId, String tradeCode, KpiCode code, BigDecimal planValue, BigDecimal actualValue) {

    public KpiLine {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(code, "code");
    }
}
