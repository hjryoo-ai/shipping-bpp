package com.example.bpp.masterdata;

import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.util.Objects;

/**
 * The price of one fuel grade in one month.
 *
 * @param priceUsdPerTon USD per metric ton, positive, 2 decimals
 */
public record FuelPriceView(Period period, FuelGrade fuelGrade, Money priceUsdPerTon) {

    public FuelPriceView {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(fuelGrade, "fuelGrade");
        Objects.requireNonNull(priceUsdPerTon, "priceUsdPerTon");
        if (!priceUsdPerTon.isUsd()) {
            throw new IllegalArgumentException("Fuel prices are in USD: " + priceUsdPerTon);
        }
        if (priceUsdPerTon.signum() <= 0) {
            throw new IllegalArgumentException("priceUsdPerTon must be positive: " + priceUsdPerTon);
        }
    }
}
