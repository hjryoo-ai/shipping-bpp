package com.example.bpp.performance.internal.web;

import com.example.bpp.performance.internal.domain.KpiCode;
import com.example.bpp.performance.internal.domain.KpiLine;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;

/** Contract schema {@code KpiRow}. Values have the KPI's decimals; {@code null} when undefined (INV-K1). */
record KpiRowResponse(Period period, String tradeCode, KpiCode kpiCode, BigDecimal planValue, BigDecimal actualValue) {

    static KpiRowResponse of(KpiLine line) {
        return new KpiRowResponse(line.period(), line.tradeCode(), line.code(), line.planValue(), line.actualValue());
    }
}
