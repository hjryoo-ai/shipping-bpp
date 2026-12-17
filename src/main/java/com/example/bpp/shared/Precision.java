package com.example.bpp.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.Optional;

/**
 * Decimal places of each kind of value ({@code docs/02-domain-model.md}, rounding table). Every
 * rounding is {@link RoundingMode#HALF_UP}, which matches PostgreSQL {@code round(numeric, int)} for
 * negative values too (-2.625 becomes -2.63).
 *
 * <p>Amounts in a currency are rounded by {@link Money} itself.
 */
public enum Precision {
    /** USD amounts after conversion and in API output. */
    USD_AMOUNT(2),
    /** Quantities (CEU, days) as stored. */
    QUANTITY_STORED(4),
    /** Quantities (CEU, days) in API output. */
    QUANTITY(2),
    /** Ratio KPIs such as {@code UTILIZATION}. */
    RATIO(4),
    /** Per-unit and per-day KPIs. */
    PER_UNIT(2),
    /** Variance percentage. */
    PERCENT(2),
    /** FX rates in API output. */
    FX_RATE(8);

    private final int scale;

    Precision(int scale) {
        this.scale = scale;
    }

    public int scale() {
        return scale;
    }

    public BigDecimal round(BigDecimal value) {
        return Objects.requireNonNull(value, "value").setScale(scale, RoundingMode.HALF_UP);
    }

    /**
     * {@code dividend ÷ divisor} rounded once to this precision. Empty when either side is missing or
     * the divisor is zero (INV-K1): an undefined ratio is {@code null} in the API, never an exception.
     */
    public Optional<BigDecimal> divide(BigDecimal dividend, BigDecimal divisor) {
        if (dividend == null || divisor == null || divisor.signum() == 0) {
            return Optional.empty();
        }
        return Optional.of(dividend.divide(divisor, scale, RoundingMode.HALF_UP));
    }
}
