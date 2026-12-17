package com.example.bpp.masterdata;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * A trade (route).
 *
 * @param code unique, {@code ^[A-Z0-9-]{2,20}$}
 * @param roundVoyageDays days of one round voyage, positive; {@code null} when unknown, and then the
 *     trade is left out of deployment calculations
 */
public record TradeView(
        long id,
        String code,
        String name,
        String originRegion,
        String destinationRegion,
        Integer roundVoyageDays,
        boolean active) {

    public TradeView {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(originRegion, "originRegion");
        Objects.requireNonNull(destinationRegion, "destinationRegion");
    }

    /** {@link #roundVoyageDays()} without {@code null}. */
    public OptionalInt roundVoyageDaysIfKnown() {
        return roundVoyageDays == null ? OptionalInt.empty() : OptionalInt.of(roundVoyageDays);
    }
}
