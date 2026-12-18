package com.example.bpp.integration.internal.domain;

import com.example.bpp.integration.internal.persistence.LoadBatchRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * At startup, a load batch still {@code RECEIVING} or {@code STAGED} belonged to a previous process and
 * nobody will finish it: it becomes {@code FAILED} with {@code finished_at} = now
 * ({@code docs/05-integration-batch.md} section 4). No cursor is saved (INV-L6); in file mode the file
 * was not moved, so the next load reads it again (INV-L5). Runs before the web server and the
 * schedules start, so it cannot touch a batch of this process.
 */
@Component
class InterruptedLoadCleaner implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InterruptedLoadCleaner.class);

    private final LoadBatchRepository batches;
    private final Clock clock;

    InterruptedLoadCleaner(LoadBatchRepository batches, Clock clock) {
        this.batches = batches;
        this.clock = clock;
    }

    @Override
    public void afterSingletonsInstantiated() {
        failInterruptedBatches();
    }

    int failInterruptedBatches() {
        int count = batches.failAllUnfinished(clock.instant());
        if (count > 0) {
            log.warn("Marked {} interrupted load batch(es) as FAILED", count);
        }
        return count;
    }
}
