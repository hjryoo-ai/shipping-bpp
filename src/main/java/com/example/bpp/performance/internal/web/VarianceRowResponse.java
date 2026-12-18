package com.example.bpp.performance.internal.web;

import com.example.bpp.performance.internal.domain.VarianceLine;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Precision;
import java.math.BigDecimal;

/** Contract schema {@code VarianceRow}. Amounts (USD) and quantities have 2 decimals, the percentage 2. */
record VarianceRowResponse(
        Period period,
        String tradeCode,
        String accountCode,
        BigDecimal planValue,
        BigDecimal actualValue,
        BigDecimal variance,
        BigDecimal variancePct) {

    static VarianceRowResponse of(VarianceLine line) {
        return new VarianceRowResponse(line.period(), line.tradeCode(), line.account().code(),
                decimal(line.planValue()), decimal(line.actualValue()), decimal(line.variance()),
                line.variancePct() == null ? null : Precision.PERCENT.round(line.variancePct()));
    }

    private static BigDecimal decimal(LineValue value) {
        return switch (value) {
            case LineValue.Quantity(BigDecimal number) -> Precision.QUANTITY.round(number);
            case LineValue.Amount amount -> Precision.USD_AMOUNT.round(amount.number());
        };
    }
}
