package com.example.bpp.platform;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A job as the API shows it. The components are exactly the contract schema {@code Job}, so
 * controllers return this record as the response body (see {@link JobService#accepted(JobView)}).
 *
 * @param result {@code null} until the job succeeds with a non-empty result
 * @param errorMessage {@code null} unless the job failed; then a text that may be shown to users
 *     ({@link UserVisibleMessage#describe(Throwable)})
 */
public record JobView(
        UUID id,
        JobType type,
        JobStatus status,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        String errorMessage,
        Map<String, Object> result) {

    public JobView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
