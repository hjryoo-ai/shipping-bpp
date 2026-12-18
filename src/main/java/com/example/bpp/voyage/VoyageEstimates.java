package com.example.bpp.voyage;

import java.util.List;

/**
 * The estimate of a voyage: one value per account in {@code voyage_estimate_line}. The performance
 * module reads it for the voyage result.
 */
public interface VoyageEstimates {

    /**
     * Replaces the whole estimate of a voyage with {@code lines} and, if given, the bunker consumption.
     * All or nothing: when any value breaks a rule nothing is written. Empty {@code lines} without
     * {@code bunker} clears the estimate.
     *
     * <p>Checks, in this order: the voyage exists, it is not {@code CANCELLED} (INV-V2), then every line
     * and the bunker consumption, all reported together.
     *
     * @param bunker the bunker consumption, converted to {@code COST_BUNKER} in USD with the fuel price
     *     of the departure month (INV-V1); {@code null} when the bunker cost is a line or not estimated
     * @param actor the JWT {@code sub} of the user
     * @throws com.example.bpp.shared.NotFoundException when the voyage does not exist
     * @throws com.example.bpp.shared.ValidationFailedException at {@code voyageId} when the voyage is
     *     {@code CANCELLED} (INV-V2); otherwise with one error per problem at {@code lines[i]},
     *     {@code lines[i].<field>}, {@code bunker} or {@code bunker.tons}: a missing value or account, an
     *     unknown account, an account named twice, a currency against the account unit or not ISO 4217
     *     (INV-P4), a negative value, a quantity with more than 4 decimals, a value too large for
     *     {@code numeric(19,4)}, {@code COST_BUNKER} given both as a line and as {@code bunker}, no fuel
     *     price for the grade in the departure month (INV-V1)
     */
    void replace(long voyageId, List<EstimateLineInput> lines, BunkerConsumption bunker, String actor);
}
