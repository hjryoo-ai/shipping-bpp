package com.example.bpp.performance.internal.domain;

import com.example.bpp.shared.Money;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * The result of one side (estimate or actual) of a voyage ({@code docs/02-domain-model.md} section 6).
 * Amounts in USD.
 *
 * @param days the {@code DAYS_VOYAGE} value, or the days from departure to arrival when there is none
 * @param resultPerDay {@code null} when {@code days} is zero (INV-K1)
 * @param tcePerDay {@code null} when {@code days} is zero (INV-K1)
 * @param utilization {@code VOL_CEU ÷ vessel capacity}, 4 decimals
 */
public record VoyageFigures(
        Money revenue,
        Money voyageCost,
        Money vesselCost,
        Money result,
        BigDecimal days,
        BigDecimal resultPerDay,
        BigDecimal tcePerDay,
        BigDecimal utilization) {

    public VoyageFigures {
        Objects.requireNonNull(revenue, "revenue");
        Objects.requireNonNull(voyageCost, "voyageCost");
        Objects.requireNonNull(vesselCost, "vesselCost");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(days, "days");
    }
}
