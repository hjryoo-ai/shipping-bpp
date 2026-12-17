package com.example.bpp.planning;

import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Period;
import java.util.Objects;

/**
 * One plan line: the value of one account for one trade in one month of a plan version.
 *
 * @param value a {@link LineValue.Amount} in the line's own currency for a {@code MONEY} account, a
 *     {@link LineValue.Quantity} (up to 4 decimals as stored) otherwise (INV-P4)
 */
public record PlanLineView(Period period, long tradeId, String tradeCode, long accountId, String accountCode, LineValue value) {

    public PlanLineView {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(tradeCode, "tradeCode");
        Objects.requireNonNull(accountCode, "accountCode");
        Objects.requireNonNull(value, "value");
    }
}
