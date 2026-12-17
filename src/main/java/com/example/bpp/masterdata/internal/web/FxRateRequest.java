package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.shared.Period;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/** Contract schema {@code FxRate} as input. {@code rate_to_usd} is {@code numeric(19,8)}. */
record FxRateRequest(
        @NotNull Period period,
        @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
        @NotNull @Positive @Digits(integer = 11, fraction = 8) BigDecimal rateToUsd) {

    FxRateView toView() {
        return new FxRateView(period, currency, rateToUsd);
    }
}
