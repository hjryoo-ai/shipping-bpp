package com.example.bpp.masterdata;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * The rate of one currency in one month of an FX rate set: {@code 1 currency = rateToUsd USD}.
 *
 * @param currency the ISO 4217 code, for example {@code EUR}
 * @param rateToUsd positive, at most 8 decimals as stored
 */
public record FxRateView(Period period, String currency, BigDecimal rateToUsd) {

    public FxRateView {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(rateToUsd, "rateToUsd");
        if (rateToUsd.signum() <= 0) {
            throw new IllegalArgumentException("rateToUsd must be positive: " + rateToUsd.toPlainString());
        }
    }
}
