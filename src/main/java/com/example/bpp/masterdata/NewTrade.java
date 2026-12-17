package com.example.bpp.masterdata;

import java.util.Objects;

/**
 * What {@link Trades#create(NewTrade)} needs. A new trade is active.
 *
 * @param roundVoyageDays {@code null} when unknown
 */
public record NewTrade(String code, String name, String originRegion, String destinationRegion, Integer roundVoyageDays) {

    public NewTrade {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(originRegion, "originRegion");
        Objects.requireNonNull(destinationRegion, "destinationRegion");
    }
}
