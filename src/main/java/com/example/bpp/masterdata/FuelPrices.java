package com.example.bpp.masterdata;

import com.example.bpp.shared.Period;
import java.util.List;
import java.util.Optional;

/**
 * Monthly fuel prices by grade. Every method joins the caller's transaction when there is one.
 */
public interface FuelPrices {

    /** All prices ordered by period, then grade code alphabetically. */
    List<FuelPriceView> list();

    /** The prices of one month ordered by grade code alphabetically. */
    List<FuelPriceView> list(Period period);

    /** The price of {@code grade} in {@code period}; empty when there is none (INV-V1 rejects that). */
    Optional<FuelPriceView> find(Period period, FuelGrade grade);

    /**
     * Inserts or overwrites the given prices; prices not named are kept. All or nothing.
     *
     * @throws com.example.bpp.shared.ValidationFailedException with one error per bad price, pointer
     *     {@code [i]}: a (period, grade) named twice
     */
    void put(List<FuelPriceView> prices);
}
