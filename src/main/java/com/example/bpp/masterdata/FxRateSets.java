package com.example.bpp.masterdata;

import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * FX rate sets and their monthly rates.
 *
 * <p>Every method joins the caller's transaction when there is one, so {@link #lock(long)} commits or
 * rolls back together with a plan version confirmation (INV-P7). A locked set never changes again
 * (INV-M1).
 */
public interface FxRateSets {

    /** All sets, without their rates, ordered by code. */
    List<FxRateSetView> list();

    Optional<FxRateSetView> findById(long id);

    Optional<FxRateSetView> findByCode(String code);

    /**
     * Creates an unlocked set without rates.
     *
     * @throws com.example.bpp.shared.ValidationFailedException at {@code code} when a set with that code
     *     exists
     */
    FxRateSetView create(NewFxRateSet set);

    /**
     * The rates of a set ordered by period and currency.
     *
     * @throws com.example.bpp.shared.NotFoundException when the set does not exist
     */
    List<FxRateView> listRates(long fxRateSetId);

    /**
     * The rate of {@code currency} in {@code period}; empty when the set has none or does not exist.
     * USD has no rate unless one was stored: callers do not convert USD.
     */
    Optional<BigDecimal> findRate(long fxRateSetId, Period period, String currency);

    /**
     * Inserts or overwrites the given rates; rates not named are kept. All or nothing.
     *
     * @throws com.example.bpp.shared.NotFoundException when the set does not exist
     * @throws com.example.bpp.shared.FxRateSetLockedException when the set is locked (INV-M1)
     * @throws com.example.bpp.shared.ValidationFailedException with one error per bad rate, pointer
     *     {@code [i]} or {@code [i].currency}: a currency that is not an ISO 4217 code, a rate with more
     *     than 8 decimals, or a (period, currency) named twice
     */
    void putRates(long fxRateSetId, List<FxRateView> rates);

    /**
     * Locks the set, holding a row lock on it until the caller's transaction ends, so that no rate
     * changes after this call in that transaction (INV-M1, INV-P7). Locking a locked set does nothing.
     * Needs a read-write transaction.
     *
     * @throws com.example.bpp.shared.NotFoundException when the set does not exist
     */
    void lock(long fxRateSetId);
}
