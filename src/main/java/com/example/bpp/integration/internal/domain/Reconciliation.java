package com.example.bpp.integration.internal.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * INV-L1: the received count must equal {@code recordCount}, and for {@code ACTUALS} and
 * {@code FX_RATES} the received total must equal {@code valueTotal} exactly. Both cover every
 * received record, before duplicates are dropped (INV-L3).
 */
public final class Reconciliation {

    private Reconciliation() {}

    /** @return why the batch does not reconcile; empty when it does */
    public static Optional<String> mismatch(Feed feed, StagingResult staging, FeedControl control) {
        if (control == null) {
            return Optional.of("No readable control values");
        }
        List<String> problems = new ArrayList<>();
        if (staging.receivedCount() != control.recordCount()) {
            problems.add("received " + staging.receivedCount() + " records, control says " + control.recordCount());
        }
        if (feed.totalField().isPresent()) {
            BigDecimal expected = control.valueTotal();
            if (expected == null) {
                problems.add("control valueTotal is missing");
            } else if (staging.receivedTotal().compareTo(expected) != 0) {
                problems.add("received total " + staging.receivedTotal().toPlainString() + ", control says "
                        + expected.toPlainString());
            }
        }
        return problems.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", problems));
    }
}
