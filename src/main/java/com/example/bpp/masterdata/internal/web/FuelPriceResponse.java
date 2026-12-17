package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;

/** Contract schema {@code FuelPrice}. The price has 2 decimals (a USD {@code Money}). */
record FuelPriceResponse(Period period, FuelGrade fuelGrade, BigDecimal priceUsdPerTon) {

    static FuelPriceResponse of(FuelPriceView price) {
        return new FuelPriceResponse(price.period(), price.fuelGrade(), price.priceUsdPerTon().amount());
    }
}
