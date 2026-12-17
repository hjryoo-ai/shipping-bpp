package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.masterdata.FuelPrices;
import com.example.bpp.masterdata.internal.persistence.FuelPriceRepository;
import com.example.bpp.shared.Period;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class FuelPriceService implements FuelPrices {

    /** {@code fuel_price.price_usd_per_ton numeric(19,2)}. */
    private static final int PRICE_PRECISION = 19;
    private static final int PRICE_SCALE = 2;

    private final FuelPriceRepository repository;

    FuelPriceService(FuelPriceRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<FuelPriceView> list() {
        return repository.findAll();
    }

    @Override
    public List<FuelPriceView> list(Period period) {
        return repository.findByPeriod(period);
    }

    @Override
    public Optional<FuelPriceView> find(Period period, FuelGrade grade) {
        return repository.find(period, grade);
    }

    @Override
    @Transactional
    public void put(List<FuelPriceView> prices) {
        Checks checks = new Checks();
        Map<String, Integer> firstIndexOfKey = new HashMap<>();
        for (int i = 0; i < prices.size(); i++) {
            FuelPriceView price = prices.get(i);
            checks.require(Checks.fits(price.priceUsdPerTon().amount(), PRICE_PRECISION, PRICE_SCALE),
                    "[" + i + "].priceUsdPerTon", "must have at most 17 integer digits and 2 decimals");
            String key = price.period() + " " + price.fuelGrade();
            Integer first = firstIndexOfKey.putIfAbsent(key, i);
            checks.require(first == null, "[" + i + "]", "duplicates [" + first + "] (" + key + ")");
        }
        checks.throwIfAny();
        repository.upsert(prices);
    }
}
