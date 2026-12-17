package com.example.bpp.voyage;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Voyages, read only. Voyages are written only by {@link VoyageIngestion}. Every method joins the
 * caller's transaction when there is one.
 */
public interface Voyages {

    Optional<VoyageView> findById(long voyageId);

    /** The voyage with this number (unique); empty when there is none (INV-A3 for actual lines). */
    Optional<VoyageView> findByVoyageNo(String voyageNo);

    /**
     * Voyages ordered by departure date, newest first, then id descending. Two queries for the voyages
     * and their count, plus one per kind of referenced master data; never one per voyage.
     *
     * @param tradeCode only this trade; {@code null} for all. An unknown code gives an empty page
     * @param departureFrom only departures on or after this date; {@code null} for no lower bound
     * @param departureTo only departures on or before this date; {@code null} for no upper bound
     * @param page zero-based, not negative
     * @param size 1 to 200
     * @throws IllegalArgumentException when {@code page} or {@code size} is out of range
     */
    VoyagePage list(String tradeCode, LocalDate departureFrom, LocalDate departureTo, int page, int size);
}
