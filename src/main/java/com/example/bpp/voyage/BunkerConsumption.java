package com.example.bpp.voyage;

import com.example.bpp.masterdata.FuelGrade;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * The bunker cost given as a consumption. Stored as {@code COST_BUNKER} in USD:
 * {@code tons × the price of grade in the departure month}, 2 decimals {@code HALF_UP} (INV-V1).
 *
 * @param tons metric tons; checked by {@link VoyageEstimates#replace}, not here: zero or greater, at most
 *     4 decimals
 */
public record BunkerConsumption(BigDecimal tons, FuelGrade grade) implements BunkerInput {

    public BunkerConsumption {
        Objects.requireNonNull(tons, "tons");
        Objects.requireNonNull(grade, "grade");
    }
}
