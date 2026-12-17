package com.example.bpp.support;

import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobView;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/** Waits until a job is {@code SUCCEEDED} or {@code FAILED}, checking often, up to a time limit. */
public final class JobAwaiter {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);
    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(10);

    private final JobService jobs;

    JobAwaiter(JobService jobs) {
        this.jobs = jobs;
    }

    public JobView awaitTermination(UUID jobId) {
        return awaitTermination(jobId, DEFAULT_TIMEOUT);
    }

    /** @throws AssertionError when the job does not exist or is still not finished at the deadline */
    public JobView awaitTermination(UUID jobId, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        JobView job;
        while (true) {
            job = jobs.find(jobId).orElseThrow(() -> new AssertionError("Job " + jobId + " does not exist"));
            if (job.status().isTerminal()) {
                return job;
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError("Job " + jobId + " still " + job.status() + " after " + timeout);
            }
            LockSupport.parkNanos(POLL_NANOS);
        }
    }
}
