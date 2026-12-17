package com.example.bpp.planning.internal.web;

import com.example.bpp.planning.PlanLineView;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Precision;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Contract schema {@code Line}. A quantity has 2 decimals. An amount stays in its own currency with
 * 2 decimals, or the currency's own decimals when it has more ({@code docs/04-api.md} section 1).
 */
record LineResponse(Period period, String tradeCode, String accountCode, BigDecimal value, String currency) {

    static LineResponse of(PlanLineView line) {
        BigDecimal value = switch (line.value()) {
            case LineValue.Quantity(BigDecimal number) -> Precision.QUANTITY.round(number);
            case LineValue.Amount(Money money) -> money.amount().setScale(
                    Math.max(Precision.USD_AMOUNT.scale(), money.currency().getDefaultFractionDigits()),
                    RoundingMode.HALF_UP);
        };
        return new LineResponse(line.period(), line.tradeCode(), line.accountCode(), value,
                LineValue.currencyOf(line.value()));
    }
}
