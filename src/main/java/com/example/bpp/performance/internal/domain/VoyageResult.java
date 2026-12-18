package com.example.bpp.performance.internal.domain;

import java.util.Objects;

/** The estimate and the actual result of a voyage. */
public record VoyageResult(long voyageId, VoyageFigures estimate, VoyageFigures actual) {

    public VoyageResult {
        Objects.requireNonNull(estimate, "estimate");
        Objects.requireNonNull(actual, "actual");
    }
}
