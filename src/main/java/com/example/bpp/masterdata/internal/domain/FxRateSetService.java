package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.FxRateSetView;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.masterdata.NewFxRateSet;
import com.example.bpp.masterdata.internal.persistence.FxRateRepository;
import com.example.bpp.masterdata.internal.persistence.FxRateSetRepository;
import com.example.bpp.shared.FxRateSetLockedException;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.ValidationFailedException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class FxRateSetService implements FxRateSets {

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    /** {@code fx_rate.rate_to_usd numeric(19,8)}. */
    private static final int RATE_PRECISION = 19;
    private static final int RATE_SCALE = 8;

    private final FxRateSetRepository sets;
    private final FxRateRepository rates;
    private final Clock clock;

    FxRateSetService(FxRateSetRepository sets, FxRateRepository rates, Clock clock) {
        this.sets = sets;
        this.rates = rates;
        this.clock = clock;
    }

    @Override
    public List<FxRateSetView> list() {
        return sets.findAllByOrderByCodeAsc().stream().map(FxRateSet::toView).toList();
    }

    @Override
    public Optional<FxRateSetView> findById(long id) {
        return sets.findById(id).map(FxRateSet::toView);
    }

    @Override
    public Optional<FxRateSetView> findByCode(String code) {
        return sets.findByCode(code).map(FxRateSet::toView);
    }

    @Override
    @Transactional
    public FxRateSetView create(NewFxRateSet set) {
        Checks checks = new Checks();
        checks.text(set.code(), 40, "code");
        if (set.description() != null) {
            checks.require(set.description().length() <= 200, "description", "must be at most 200 characters");
        }
        checks.throwIfAny();
        if (sets.existsByCode(set.code())) {
            throw duplicate(set.code());
        }
        try {
            return sets.saveAndFlush(new FxRateSet(set.code(), set.description(), clock.instant())).toView();
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolations.violates(e, "uq_fx_rate_set_code")) {
                throw duplicate(set.code());
            }
            throw e;
        }
    }

    @Override
    public List<FxRateView> listRates(long fxRateSetId) {
        if (!sets.existsById(fxRateSetId)) {
            throw notFound(fxRateSetId);
        }
        return rates.findBySet(fxRateSetId);
    }

    @Override
    public Optional<BigDecimal> findRate(long fxRateSetId, Period period, String currency) {
        return rates.findRate(fxRateSetId, period, currency);
    }

    @Override
    @Transactional
    public void putRates(long fxRateSetId, List<FxRateView> newRates) {
        FxRateSet set = sets.findByIdForUpdate(fxRateSetId).orElseThrow(() -> notFound(fxRateSetId));
        if (set.isLocked()) {
            throw new FxRateSetLockedException("FX rate set " + set.code() + " is locked");
        }
        Checks checks = new Checks();
        Map<String, Integer> firstIndexOfKey = new HashMap<>();
        for (int i = 0; i < newRates.size(); i++) {
            FxRateView rate = newRates.get(i);
            checks.require(isIsoCurrency(rate.currency()), "[" + i + "].currency", "must be an ISO 4217 currency code");
            checks.require(Checks.fits(rate.rateToUsd(), RATE_PRECISION, RATE_SCALE), "[" + i + "].rateToUsd",
                    "must have at most 11 integer digits and 8 decimals");
            String key = rate.period() + " " + rate.currency();
            Integer first = firstIndexOfKey.putIfAbsent(key, i);
            checks.require(first == null, "[" + i + "]", "duplicates [" + first + "] (" + key + ")");
        }
        checks.throwIfAny();
        rates.upsert(fxRateSetId, newRates);
    }

    @Override
    @Transactional
    public void lock(long fxRateSetId) {
        FxRateSet set = sets.findByIdForUpdate(fxRateSetId).orElseThrow(() -> notFound(fxRateSetId));
        if (!set.isLocked()) {
            set.lock();
            // Write now, not at commit: a caller in a read-only transaction must fail here, loudly.
            sets.flush();
        }
    }

    private static boolean isIsoCurrency(String code) {
        if (!CURRENCY.matcher(code).matches()) {
            return false;
        }
        try {
            Currency.getInstance(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static NotFoundException notFound(long fxRateSetId) {
        return new NotFoundException("FX rate set", fxRateSetId);
    }

    private static ValidationFailedException duplicate(String code) {
        return ValidationFailedException.at("code", "An FX rate set with code " + code + " already exists");
    }
}
