package com.example.bpp.performance.internal.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * One KPI of one scope and side.
 *
 * @param value at the KPI's precision; {@code null} when the denominator is zero or missing (INV-K1)
 */
record KpiValue(KpiCode code, BigDecimal value) {

    KpiValue {
        Objects.requireNonNull(code, "code");
    }
}
