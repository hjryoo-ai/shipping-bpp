package com.example.bpp.platform.internal.domain;

import com.example.bpp.platform.internal.persistence.JobRecordRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * At startup, a job still {@code QUEUED} or {@code RUNNING} belonged to a previous process and will
 * never start or finish: it becomes {@code FAILED} ({@code docs/01-architecture.md} section 5).
 * Runs after all singletons (so after Flyway) and before the web server accepts requests, so it
 * cannot touch a job submitted by this process.
 */
@Component
class InterruptedJobCleaner implements SmartInitializingSingleton {

    static final String INTERRUPTED_MESSAGE = "interrupted by restart";

    private static final Logger log = LoggerFactory.getLogger(InterruptedJobCleaner.class);

    private final JobRecordRepository jobs;
    private final Clock clock;

    InterruptedJobCleaner(JobRecordRepository jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
    }

    @Override
    public void afterSingletonsInstantiated() {
        failInterruptedJobs();
    }

    int failInterruptedJobs() {
        int count = jobs.failAllUnfinished(INTERRUPTED_MESSAGE, clock.instant());
        if (count > 0) {
            log.warn("Marked {} interrupted job(s) as FAILED", count);
        }
        return count;
    }
}
