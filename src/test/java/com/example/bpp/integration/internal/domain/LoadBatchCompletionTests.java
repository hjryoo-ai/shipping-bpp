package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.integration.internal.persistence.LoadBatchRepository;
import com.example.bpp.integration.internal.persistence.StagedRecordRepository;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobType;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.TestClock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** How a batch ends after its Spring Batch job. */
@IntegrationTest
class LoadBatchCompletionTests {

    @Autowired
    LoadBatchCompletion completion;

    @Autowired
    LoadBatchRepository batches;

    @Autowired
    StagedRecordRepository staged;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestClock clock;

    final JobContext job = new JobContext(UUID.randomUUID(), JobType.LOAD, "alice");

    @Test
    void aRecordLeftReceivedFailsTheBatchAndSavesNoCursor() {
        long id = stagedBatch();
        staged.insertAll(id, List.of(
                new StagedRecord("a", clock.instant(), "{}", StageStatus.RECEIVED, null, null)));

        BatchResult result = completion.complete(job, run(id, "next"), execution(BatchStatus.COMPLETED), null);

        assertThat(result.status()).isEqualTo(LoadStatus.FAILED);
        assertThat(result.reason()).isEqualTo("1 record(s) could not be applied");
        assertThat(jdbc.sql("select count(*) from feed_cursor").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select actor || ' ' || action || ' ' || (detail ->> 'status') from audit_log")
                .query(String.class).single())
                .isEqualTo("alice LOAD_BATCH_FINISHED FAILED");
    }

    @Test
    void aBatchWithNothingLeftIsAppliedAndSavesTheCursor() {
        long id = stagedBatch();

        BatchResult result = completion.complete(job, run(id, "next"), execution(BatchStatus.COMPLETED), null);

        assertThat(result.status()).isEqualTo(LoadStatus.APPLIED);
        assertThat(result.batch().finishedAt()).isEqualTo(clock.instant());
        assertThat(jdbc.sql("select cursor_value from feed_cursor").query(String.class).single()).isEqualTo("next");
    }

    @Test
    void aJobThatDidNotRunFailsTheBatch() {
        long id = batches.insertReceiving(SourceSystem.CARGO, Feed.ACTUALS, null, clock.instant());

        BatchResult result = completion.complete(job, run(id, "next"), null, new IllegalStateException("boom"));

        assertThat(result.status()).isEqualTo(LoadStatus.FAILED);
        // The reason becomes the job's errorMessage, so an unexpected exception's text stays in the log
        // (docs/01-architecture.md section 5).
        assertThat(result.reason()).isEqualTo("unexpected error (IllegalStateException), see the server log");
        assertThat(jdbc.sql("select count(*) from feed_cursor").query(Integer.class).single()).isZero();
    }

    @Test
    void keepsTheMessageOfADomainFailureAsTheReason() {
        long id = batches.insertReceiving(SourceSystem.CARGO, Feed.ACTUALS, null, clock.instant());

        BatchResult result = completion.complete(job, run(id, null), null, new LoadFailedException("Load batch 3 failed: x"));

        assertThat(result.reason()).isEqualTo("Load batch 3 failed: x");
    }

    @Test
    void aFailedJobFailsTheBatch() {
        long id = stagedBatch();

        BatchResult result = completion.complete(job, run(id, null), execution(BatchStatus.FAILED), null);

        assertThat(result.status()).isEqualTo(LoadStatus.FAILED);
        assertThat(result.reason()).isEqualTo("the job ended FAILED");
    }

    private long stagedBatch() {
        long id = batches.insertReceiving(SourceSystem.CARGO, Feed.ACTUALS, null, clock.instant());
        batches.markStaged(id, 1, 0, 1, null, null);
        return id;
    }

    private BatchRun run(long id, String nextCursor) {
        return new BatchRun(id, SourceSystem.CARGO, Feed.ACTUALS, new FeedPage(List.of(), null, nextCursor, "test"),
                clock.instant());
    }

    private static JobExecution execution(BatchStatus status) {
        JobExecution execution = new JobExecution(1L, new JobInstance(1L, LoadJobFactory.JOB_NAME), new JobParameters());
        execution.setStatus(status);
        return execution;
    }
}
