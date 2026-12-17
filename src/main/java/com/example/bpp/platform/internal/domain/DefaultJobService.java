package com.example.bpp.platform.internal.domain;

import com.example.bpp.platform.JobBody;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.platform.internal.persistence.JobRecordRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
class DefaultJobService implements JobService {

    private final JobRecordRepository jobs;
    private final JobRunner runner;
    private final Clock clock;

    DefaultJobService(JobRecordRepository jobs, JobRunner runner, Clock clock) {
        this.jobs = jobs;
        this.runner = runner;
        this.clock = clock;
    }

    /**
     * Joins the caller's transaction or starts one. Either way the body is handed to the runner from
     * {@code afterCommit}, so it never starts before the row is visible to other connections and never
     * starts at all if the transaction rolls back.
     */
    @Override
    @Transactional
    public JobView submit(JobType type, String requestedBy, Map<String, ?> params, JobBody body) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(params, "params");
        Objects.requireNonNull(body, "body");
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Transaction synchronization is required to start jobs after commit");
        }

        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        jobs.insertQueued(id, type, params, requestedBy, now);

        JobContext context = new JobContext(id, type, requestedBy);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                runner.start(context, body);
            }
        });
        return new JobView(id, type, JobStatus.QUEUED, now, null, null, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<JobView> find(UUID jobId) {
        return jobs.find(jobId);
    }
}
