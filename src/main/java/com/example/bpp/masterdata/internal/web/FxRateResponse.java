package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Precision;
import java.math.BigDecimal;

/** Contract schema {@code FxRate}. The rate has 8 decimals. */
record FxRateResponse(Period period, String currency, BigDecimal rateToUsd) {

    static FxRateResponse of(FxRateView rate) {
        return new FxRateResponse(rate.period(), rate.currency(), Precision.FX_RATE.round(rate.rateToUsd()));
    }
}
