package com.example.bpp.masterdata;

import java.util.Objects;

/**
 * What {@link FxRateSets#create(NewFxRateSet)} needs. A new set is unlocked and has no rates.
 *
 * @param description {@code null} for none
 */
public record NewFxRateSet(String code, String description) {

    public NewFxRateSet {
        Objects.requireNonNull(code, "code");
    }
}
