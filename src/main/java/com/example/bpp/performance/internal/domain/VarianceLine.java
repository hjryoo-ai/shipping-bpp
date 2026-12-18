package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * One row of {@code docs/sql/variance.sql}: plan and actual of one (month, trade, account). A
 * {@code MONEY} account has USD amounts converted line by line with the plan version's FX rate set; the
 * missing side is zero. Values keep the stored precision; the API rounds them for output.
 *
 * @param variance {@code actual − plan}
 * @param variancePct {@code (actual − plan) ÷ |plan| × 100}, 2 decimals; {@code null} when the plan is zero
 */
public record VarianceLine(
        Period period,
        long tradeId,
        String tradeCode,
        AccountView account,
        LineValue planValue,
        LineValue actualValue,
        LineValue variance,
        BigDecimal variancePct) {

    public VarianceLine {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(tradeCode, "tradeCode");
        Objects.requireNonNull(account, "account");
        Objects.requireNonNull(planValue, "planValue");
        Objects.requireNonNull(actualValue, "actualValue");
        Objects.requireNonNull(variance, "variance");
    }
}
