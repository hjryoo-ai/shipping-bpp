package com.example.bpp.integration.internal.domain;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/** {@code bpp.load.records} and {@code bpp.load.reconciliation.failures} ({@code docs/01-architecture.md} section 10). */
@Component
class LoadMetrics {

    static final String RECORDS = "bpp.load.records";
    static final String RECONCILIATION_FAILURES = "bpp.load.reconciliation.failures";

    private final MeterRegistry registry;

    LoadMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    void finished(LoadBatchView batch) {
        count(batch, "APPLIED", batch.appliedCount());
        count(batch, "SKIPPED", batch.skippedCount());
        count(batch, "REJECTED", batch.rejectedCount());
        if (batch.status() == LoadStatus.RECON_FAILED) {
            Counter.builder(RECONCILIATION_FAILURES)
                    .description("Load batches whose control values did not match")
                    .tag("source", batch.source().name())
                    .tag("feed", batch.feed().name())
                    .register(registry)
                    .increment();
        }
    }

    private void count(LoadBatchView batch, String outcome, int amount) {
        Counter.builder(RECORDS)
                .description("Staged records by outcome")
                .tag("source", batch.source().name())
                .tag("feed", batch.feed().name())
                .tag("outcome", outcome)
                .register(registry)
                .increment(amount);
    }
}
