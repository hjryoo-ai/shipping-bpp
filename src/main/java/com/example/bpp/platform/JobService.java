package com.example.bpp.platform;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;

/**
 * Runs long work (load, optimization, month-end close) asynchronously and tracks it in {@code job}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>The job row is written {@code QUEUED} in the caller's transaction if there is one, otherwise
 *       in its own. The body starts only <em>after that transaction commits</em>. If it rolls back,
 *       neither the row nor the run exists.
 *   <li>The body runs on a new virtual thread with the job id in the log MDC key {@code jobId}.
 *       The job is {@code RUNNING} while it runs, then {@code SUCCEEDED} with the returned result or
 *       {@code FAILED} with {@link UserVisibleMessage#describe(Throwable)} of the exception: its message
 *       only for a {@link com.example.bpp.shared.DomainException} or a {@link UserVisibleMessage},
 *       otherwise a generic text naming the exception type. The stack trace goes to the log only.
 *   <li>Each run is timed as {@code bpp.job.duration} with tags {@code type} and {@code status}.
 *   <li>At startup, jobs left {@code RUNNING} become {@code FAILED} with
 *       {@code "interrupted by restart"}.
 * </ul>
 */
public interface JobService {

    /** Base path of the job resource; {@code Location} is this plus the job id. */
    String JOBS_PATH = "/api/v1/jobs/";

    /**
     * Records a job and schedules {@code body} to run after commit.
     *
     * @param requestedBy the JWT {@code sub} of the caller
     * @param params job parameters kept in {@code job.params} for audit; JSON-serializable values,
     *     {@code Map.of()} for none
     * @return the job as {@code QUEUED}
     */
    JobView submit(JobType type, String requestedBy, Map<String, ?> params, JobBody body);

    Optional<JobView> find(UUID jobId);

    /** {@code 202 Accepted} with {@code Location: /api/v1/jobs/{id}} and the job as body. */
    static ResponseEntity<JobView> accepted(JobView job) {
        return ResponseEntity.accepted().location(URI.create(JOBS_PATH + job.id())).body(job);
    }
}
