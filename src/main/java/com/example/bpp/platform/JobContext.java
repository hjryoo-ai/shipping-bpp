package com.example.bpp.platform;

import java.util.Objects;
import java.util.UUID;

/**
 * What a running job body knows about its job.
 *
 * @param jobId the id returned by {@link JobService#submit}; already committed in {@code job}, so
 *     rows that reference {@code job(id)} can be written
 * @param type the job type
 * @param requestedBy the JWT {@code sub} of the user who submitted the job
 */
public record JobContext(UUID jobId, JobType type, String requestedBy) {

    public JobContext {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(requestedBy, "requestedBy");
    }
}
