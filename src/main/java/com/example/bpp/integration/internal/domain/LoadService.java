package com.example.bpp.integration.internal.domain;

import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.LoadInProgressException;
import com.example.bpp.shared.ValidationFailedException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Starts loads as jobs ({@code JobType.LOAD}). Not transactional itself: the job is written in the
 * caller's transaction if there is one, otherwise in its own, and runs after that commit.
 */
@Service
public class LoadService {

    /** The requester of scheduled loads. */
    public static final String SCHEDULER = "scheduler";

    private static final Logger log = LoggerFactory.getLogger(LoadService.class);

    private final SourceFeedClients clients;
    private final LoadGate gate;
    private final LoadRunner runner;
    private final JobService jobs;
    private final BppProperties properties;

    LoadService(SourceFeedClients clients, LoadGate gate, LoadRunner runner, JobService jobs,
            BppProperties properties) {
        this.clients = clients;
        this.gate = gate;
        this.runner = runner;
        this.jobs = jobs;
        this.properties = properties;
    }

    /**
     * {@code POST /integration/loads}. Checks the combination of source and feed against
     * {@code docs/05-integration-batch.md} section 1, then that the source is enabled.
     *
     * @throws ValidationFailedException for a combination the table does not have, or a disabled source
     * @throws LoadInProgressException when a load of the same source and feed is queued or running (INV-L2)
     */
    public JobView start(SourceSystem source, Feed feed, String requestedBy) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(feed, "feed");
        if (!source.sends(feed)) {
            throw ValidationFailedException.at("feed", source + " does not send " + feed);
        }
        SourceFeedClient client = clients.find(source)
                .orElseThrow(() -> ValidationFailedException.at("source", "Source " + source + " is disabled"));
        return submit(client, List.of(feed), requestedBy)
                .orElseThrow(() -> new LoadInProgressException(
                        "A load of " + source + " " + feed + " is already queued or running"));
    }

    /**
     * A scheduled run: every feed of the source in order, as one job requested by {@value #SCHEDULER}.
     * Empty when the source is disabled or one of its feeds is already loading.
     */
    public Optional<JobView> startScheduled(SourceSystem source) {
        Optional<SourceFeedClient> client = clients.find(source);
        if (client.isEmpty() || source.feeds().isEmpty()) {
            return Optional.empty();
        }
        Optional<JobView> job = submit(client.get(), source.feeds(), SCHEDULER);
        if (job.isEmpty()) {
            log.warn("Scheduled load of {} skipped: a load of it is already queued or running", source);
        }
        return job;
    }

    private Optional<JobView> submit(SourceFeedClient client, List<Feed> feeds, String requestedBy) {
        List<LoadGate.Key> keys = feeds.stream().map(feed -> new LoadGate.Key(client.source(), feed)).toList();
        Optional<LoadGate.Claim> claimed = gate.tryClaim(keys, this::isFinished);
        if (claimed.isEmpty()) {
            return Optional.empty();
        }
        LoadGate.Claim claim = claimed.get();
        try {
            Map<String, Object> params = Map.of(
                    "source", client.source().name(),
                    "feeds", feeds.stream().map(Feed::name).toList(),
                    "chunkSize", properties.integration().chunkSize());
            JobView job = jobs.submit(JobType.LOAD, requestedBy, params, context -> {
                try {
                    return runner.run(context, client, feeds);
                } finally {
                    gate.release(claim);
                }
            });
            claim.attach(job.id());
            releaseIfRolledBack(claim);
            return Optional.of(job);
        } catch (RuntimeException e) {
            gate.release(claim);
            throw e;
        }
    }

    /** Inside a caller's transaction the job exists only if it commits. */
    private void releaseIfRolledBack(LoadGate.Claim claim) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        gate.release(claim);
                    }
                }
            });
        }
    }

    private boolean isFinished(UUID jobId) {
        return jobs.find(jobId).map(job -> job.status().isTerminal()).orElse(false);
    }
}
