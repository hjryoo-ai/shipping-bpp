package com.example.bpp.integration.internal.domain;

import com.example.bpp.integration.internal.persistence.LoadBatchRepository;
import com.example.bpp.integration.internal.persistence.StagedRecordRepository;
import com.example.bpp.integration.internal.persistence.StagedRecordRepository.Outcome;
import com.example.bpp.integration.internal.persistence.StagedRecordRepository.ReceivedRow;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.shared.IngestOutcome;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemReader;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds the Spring Batch job of one load batch ({@code docs/05-integration-batch.md} section 4,
 * "Spring Batch 잡"): {@code stage}, {@code reconcile}, then {@code apply} unless reconciliation failed.
 * Every step runs in the application's transaction manager, so the savepoints of the ingestion APIs
 * live in the chunk's transaction. A new job object per batch keeps readers and writers apart when
 * several sources load at the same time.
 */
@Component
class LoadJobFactory {

    static final String JOB_NAME = "loadJob";
    static final String STAGE_STEP = "stage";
    static final String RECONCILE_STEP = "reconcile";
    static final String APPLY_STEP = "apply";
    static final String RECON_FAILED = "RECON_FAILED";
    static final String LOAD_BATCH_ID = "loadBatchId";

    private static final Logger log = LoggerFactory.getLogger(LoadJobFactory.class);

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final LoadBatchRepository batches;
    private final StagedRecordRepository staged;
    private final RecordApplier applier;
    private final Stager stager;
    private final int chunkSize;

    LoadJobFactory(JobRepository jobRepository, PlatformTransactionManager transactionManager,
            LoadBatchRepository batches, StagedRecordRepository staged, RecordApplier applier, JsonMapper json,
            BppProperties properties) {
        this.jobRepository = jobRepository;
        this.transactionManager = transactionManager;
        this.batches = batches;
        this.staged = staged;
        this.applier = applier;
        this.stager = new Stager(json);
        this.chunkSize = properties.integration().chunkSize();
    }

    /** The batch id is the only identifying parameter, so every batch is a new job instance. */
    static JobParameters parameters(long loadBatchId) {
        return new JobParametersBuilder().addLong(LOAD_BATCH_ID, loadBatchId).toJobParameters();
    }

    Job create(BatchRun run) {
        Step stage = new StepBuilder(STAGE_STEP, jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    stage(run);
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
        Step reconcile = new StepBuilder(RECONCILE_STEP, jobRepository)
                .tasklet((contribution, chunkContext) -> {
                    Optional<String> mismatch = Reconciliation.mismatch(run.feed(), run.staging(), run.page().control());
                    mismatch.ifPresent(reason -> {
                        log.warn("Load batch {} does not reconcile: {}", run.loadBatchId(), reason);
                        contribution.setExitStatus(new ExitStatus(RECON_FAILED, reason));
                    });
                    return RepeatStatus.FINISHED;
                }, transactionManager)
                .build();
        Step apply = new StepBuilder(APPLY_STEP, jobRepository)
                .<ReceivedRow, ReceivedRow>chunk(chunkSize)
                .transactionManager(transactionManager)
                .reader(new ReceivedRecordReader(staged, run.loadBatchId(), chunkSize))
                .writer(new ApplyingWriter(run))
                .build();
        return new JobBuilder(JOB_NAME, jobRepository)
                .start(stage)
                .next(reconcile)
                .on(RECON_FAILED).end()
                .from(reconcile).on(ExitStatus.COMPLETED.getExitCode()).to(apply)
                .end()
                .build();
    }

    /** INV-L3, INV-L4: every received record is kept, broken ones as rejected. One transaction. */
    private void stage(BatchRun run) {
        StagingResult result = stager.stage(run.feed(), run.page().rawRecords(), run.startedAt());
        staged.insertAll(run.loadBatchId(), result.records());
        FeedControl control = run.page().control();
        boolean marked = batches.markStaged(run.loadBatchId(), result.receivedCount(), result.rejectedCount(),
                control == null ? null : control.recordCount(),
                control == null ? null : control.valueTotal(),
                run.feed().totalField().isPresent() ? result.receivedTotal() : null);
        if (!marked) {
            throw new IllegalStateException("Load batch " + run.loadBatchId() + " is no longer RECEIVING");
        }
        run.staged(result);
        log.info("Load batch {} staged {} of {} received record(s) from {}", run.loadBatchId(),
                result.records().size(), result.receivedCount(), run.page().origin());
    }

    /** {@code RECEIVED} records by id, a chunk at a time, after the last one read (keyset). */
    static final class ReceivedRecordReader implements ItemReader<ReceivedRow> {

        private final StagedRecordRepository staged;
        private final long loadBatchId;
        private final int pageSize;
        private final Deque<ReceivedRow> buffer = new ArrayDeque<>();
        private long lastId;

        ReceivedRecordReader(StagedRecordRepository staged, long loadBatchId, int pageSize) {
            this.staged = staged;
            this.loadBatchId = loadBatchId;
            this.pageSize = pageSize;
        }

        @Override
        public ReceivedRow read() {
            if (buffer.isEmpty()) {
                buffer.addAll(staged.findReceived(loadBatchId, lastId, pageSize));
            }
            ReceivedRow row = buffer.poll();
            if (row != null) {
                lastId = row.id();
            }
            return row;
        }
    }

    /**
     * Applies each record through the owning module's API and records the outcome in the chunk's
     * transaction (INV-L4). A record whose ingestion throws stays {@code RECEIVED}; the batch then ends
     * {@code FAILED}.
     */
    final class ApplyingWriter implements ItemWriter<ReceivedRow> {

        private final BatchRun run;

        ApplyingWriter(BatchRun run) {
            this.run = run;
        }

        @Override
        public void write(Chunk<? extends ReceivedRow> chunk) {
            List<Outcome> outcomes = new ArrayList<>(chunk.size());
            int applied = 0;
            int skipped = 0;
            int rejected = 0;
            for (ReceivedRow row : chunk.getItems()) {
                IngestOutcome outcome;
                try {
                    outcome = applier.apply(run.source(), run.feed(), row.payload(), run.loadBatchId());
                } catch (RuntimeException e) {
                    log.error("Record {} could not be applied ({}); it stays RECEIVED", row.sourceKey(),
                            e.getClass().getName(), e);
                    continue;
                }
                switch (outcome) {
                    case IngestOutcome.Applied _ -> {
                        applied++;
                        outcomes.add(new Outcome(row.id(), StageStatus.APPLIED, null, null));
                    }
                    case IngestOutcome.Skipped _ -> {
                        skipped++;
                        outcomes.add(new Outcome(row.id(), StageStatus.SKIPPED, null, null));
                    }
                    case IngestOutcome.Rejected(var reason, var detail) -> {
                        rejected++;
                        log.info("Record {} rejected: {} {}", row.sourceKey(), reason, detail);
                        outcomes.add(new Outcome(row.id(), StageStatus.REJECTED, reason, detail));
                    }
                }
            }
            staged.recordOutcomes(outcomes);
            batches.addCounts(run.loadBatchId(), applied, skipped, rejected);
        }
    }
}
