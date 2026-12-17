package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

/**
 * Contract schema {@code FuelPrice} as input. {@code price_usd_per_ton} is {@code numeric(19,2)}; more
 * decimals are rejected rather than rounded.
 */
record FuelPriceRequest(
        @NotNull Period period,
        @NotNull FuelGrade fuelGrade,
        @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal priceUsdPerTon) {

    FuelPriceView toView() {
        return new FuelPriceView(period, fuelGrade, Money.usd(priceUsdPerTon));
    }
}
