package com.example.bpp.performance.internal.domain;

import com.example.bpp.performance.internal.persistence.PeriodCloseRepository;
import com.example.bpp.shared.Period;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * At startup, a {@code period_close} row still {@code CLOSING} belonged to a close of a previous process
 * that never finished: it is deleted, reopening the month (INV-C6, {@code docs/05-integration-batch.md}
 * section 5). A {@code CLOSING} month has no snapshot rows (they are written with {@code CLOSED} in one
 * transaction). The job itself becomes {@code FAILED} through {@code platform}. Runs before the web server
 * accepts requests, so it cannot touch a close of this process.
 */
@Component
class InterruptedCloseCleaner implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InterruptedCloseCleaner.class);

    private final PeriodCloseRepository closes;

    InterruptedCloseCleaner(PeriodCloseRepository closes) {
        this.closes = closes;
    }

    @Override
    public void afterSingletonsInstantiated() {
        reopenInterruptedCloses();
    }

    List<Period> reopenInterruptedCloses() {
        List<Period> reopened = closes.deleteAllClosing();
        if (!reopened.isEmpty()) {
            log.warn("Reopened {} month(s) left CLOSING by an interrupted close: {}", reopened.size(), reopened);
        }
        return reopened;
    }
}
