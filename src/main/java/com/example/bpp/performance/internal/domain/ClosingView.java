package com.example.bpp.performance.internal.domain;

import com.example.bpp.shared.Period;
import java.time.Instant;
import java.util.Objects;

/**
 * The close state of a month, the contract's {@code Closing}.
 *
 * @param planVersionId {@code null} when {@code OPEN}
 * @param closedBy {@code null} unless {@code CLOSED}
 * @param closedAt {@code null} unless {@code CLOSED}
 */
public record ClosingView(Period period, CloseStatus status, Long planVersionId, String closedBy, Instant closedAt) {

    public ClosingView {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(status, "status");
    }

    static ClosingView open(Period period) {
        return new ClosingView(period, CloseStatus.OPEN, null, null, null);
    }
}
