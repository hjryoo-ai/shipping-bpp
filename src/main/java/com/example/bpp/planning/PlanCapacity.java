package com.example.bpp.planning;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * The {@code CAP_CEU} plan value of one trade in one month, as the deployment plan gives it (INV-D3).
 *
 * @param capacityCeu zero or more, at most 4 decimals and 15 integer digits
 */
public record PlanCapacity(Period period, long tradeId, BigDecimal capacityCeu) {

    public PlanCapacity {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(capacityCeu, "capacityCeu");
    }
}
