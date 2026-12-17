package com.example.bpp.masterdata;

import java.util.Objects;

/**
 * An FX rate set without its rates.
 *
 * @param description {@code null} when there is none
 * @param locked a locked set never changes again (INV-M1); confirming a plan version locks its set
 *     (INV-P7)
 */
public record FxRateSetView(long id, String code, String description, boolean locked) {

    public FxRateSetView {
        Objects.requireNonNull(code, "code");
    }
}
