package com.example.bpp.integration.internal.domain;

import java.util.Locale;
import java.util.Optional;

/** The feeds of the canonical inbound contract ({@code docs/05-integration-batch.md} section 2). */
public enum Feed {
    VOYAGES,
    ACTUALS,
    FX_RATES;

    /** The inbox folder of this feed in file mode: the lower-case name, for example {@code actuals}. */
    public String folderName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * The record field whose values the control total adds up: {@code value} for {@code ACTUALS},
     * {@code rateToUsd} for {@code FX_RATES}, none for {@code VOYAGES} (count only).
     */
    public Optional<String> totalField() {
        return switch (this) {
            case VOYAGES -> Optional.empty();
            case ACTUALS -> Optional.of("value");
            case FX_RATES -> Optional.of("rateToUsd");
        };
    }
}
