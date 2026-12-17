package com.example.bpp.platform.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.TestClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class JobServiceTests {

    /** A negative wait: long enough for a wrongly started body to show up, short enough for a test. */
    private static final long NOT_STARTED_WAIT_MS = 300;

    @Autowired
    JobService jobs;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestClock clock;

    @Autowired
    MeterRegistry meters;

    @Autowired
    InterruptedJobCleaner cleaner;

    @Test
    void runsTheBodyAndStoresItsResult() {
        AtomicReference<JobContext> seen = new AtomicReference<>();
        AtomicReference<String> mdcJobId = new AtomicReference<>();
        AtomicReference<Boolean> virtual = new AtomicReference<>();

        JobView submitted = jobs.submit(JobType.LOAD, "alice", Map.of("source", "CARGO"), context -> {
            seen.set(context);
            mdcJobId.set(MDC.get("jobId"));
            virtual.set(Thread.currentThread().isVirtual());
            return Map.of("loadBatchId", 3, "total", new BigDecimal("16843800.50"));
        });

        assertThat(submitted.status()).isEqualTo(JobStatus.QUEUED);
        assertThat(submitted.createdAt()).isEqualTo(TestClock.DEFAULT_INSTANT);

        JobView done = awaiter.awaitTermination(submitted.id());

        assertThat(done.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(done.type()).isEqualTo(JobType.LOAD);
        assertThat(done.startedAt()).isEqualTo(TestClock.DEFAULT_INSTANT);
        assertThat(done.finishedAt()).isEqualTo(TestClock.DEFAULT_INSTANT);
        assertThat(done.errorMessage()).isNull();
        assertThat(done.result()).containsEntry("loadBatchId", 3).containsEntry("total", "16843800.50");

        assertThat(seen.get()).isEqualTo(new JobContext(submitted.id(), JobType.LOAD, "alice"));
        assertThat(mdcJobId.get()).isEqualTo(submitted.id().toString());
        assertThat(virtual.get()).isTrue();

        Map<String, Object> row = jdbc.sql("select requested_by, params::text as params from job where id = :id")
                .param("id", submitted.id())
                .query()
                .singleRow();
        assertThat(row).containsEntry("requested_by", "alice");
        assertThat((String) row.get("params")).contains("\"source\": \"CARGO\"");
    }

    @Test
    void storesNoResultWhenTheBodyReturnsAnEmptyMap() {
        JobView done = awaiter.awaitTermination(jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of(), context -> Map.of()).id());

        assertThat(done.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(done.result()).isNull();
    }

    @Test
    void failsTheJobWithTheExceptionMessage() {
        JobView submitted = jobs.submit(JobType.OPTIMIZE_DEPLOYMENT, "alice", Map.of(), context -> {
            throw new IllegalStateException("solver returned an infeasible plan");
        });

        JobView done = awaiter.awaitTermination(submitted.id());

        assertThat(done.status()).isEqualTo(JobStatus.FAILED);
        assertThat(done.errorMessage()).isEqualTo("solver returned an infeasible plan");
        assertThat(done.finishedAt()).isNotNull();
        assertThat(done.result()).isNull();
    }

    @Test
    void usesTheExceptionTypeWhenThereIsNoMessage() {
        JobView done = awaiter.awaitTermination(jobs.submit(JobType.LOAD, "alice", Map.of(), context -> {
            throw new NullPointerException();
        }).id());

        assertThat(done.errorMessage()).isEqualTo("java.lang.NullPointerException");
    }

    @Test
    void startsTheBodyOnlyAfterTheCallersTransactionCommits() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<String> statusSeenByBody = new AtomicReference<>();

        UUID id = transactions.execute(tx -> {
            JobView job = jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of(), context -> {
                started.countDown();
                // A row that references job(id), like period_close.job_id, needs the job row committed.
                statusSeenByBody.set(jdbc.sql("select status from job where id = :id")
                        .param("id", context.jobId())
                        .query(String.class)
                        .optional()
                        .orElse("<not visible>"));
                return Map.of();
            });
            try {
                assertThat(started.await(NOT_STARTED_WAIT_MS, TimeUnit.MILLISECONDS))
                        .as("body started before commit")
                        .isFalse();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return job.id();
        });

        assertThat(awaiter.awaitTermination(id).status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(statusSeenByBody.get()).isEqualTo("RUNNING");
    }

    @Test
    void leavesNoJobWhenTheCallersTransactionRollsBack() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<UUID> id = new AtomicReference<>();

        transactions.executeWithoutResult(tx -> {
            id.set(jobs.submit(JobType.LOAD, "alice", Map.of(), context -> {
                started.countDown();
                return Map.of();
            }).id());
            tx.setRollbackOnly();
        });

        assertThat(jobs.find(id.get())).isEmpty();
        assertThat(jdbc.sql("select count(*) from job").query(Long.class).single()).isZero();
        assertThat(started.await(NOT_STARTED_WAIT_MS, TimeUnit.MILLISECONDS)).isFalse();
    }

    @Test
    void timesEachRunByTypeAndStatus() {
        double before = count("MONTH_END_CLOSE", "FAILED");

        awaiter.awaitTermination(jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of(), context -> {
            throw new IllegalStateException("x");
        }).id());

        assertThat(count("MONTH_END_CLOSE", "FAILED")).isEqualTo(before + 1);
    }

    /** docs/01-architecture.md section 5: the owner of a state cleans up what a previous process left unfinished. */
    @Test
    void marksJobsLeftRunningByAPreviousProcessAsFailed() {
        UUID running = insertJob("RUNNING");
        UUID succeeded = insertJob("SUCCEEDED");
        UUID failed = insertJob("FAILED");
        clock.set(Instant.parse("2027-03-01T00:00:00Z"));

        int cleaned = cleaner.failInterruptedJobs();

        assertThat(cleaned).isEqualTo(1);
        JobView interrupted = jobs.find(running).orElseThrow();
        assertThat(interrupted.status()).isEqualTo(JobStatus.FAILED);
        assertThat(interrupted.errorMessage()).isEqualTo("interrupted by restart");
        assertThat(interrupted.finishedAt()).isEqualTo(Instant.parse("2027-03-01T00:00:00Z"));
        assertThat(jobs.find(succeeded).orElseThrow().status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(jobs.find(failed).orElseThrow().errorMessage()).isNull();
    }

    @Test
    void marksJobsLeftQueuedByAPreviousProcessAsFailed() {
        UUID queued = insertJob("QUEUED");
        UUID running = insertJob("RUNNING");
        UUID succeeded = insertJob("SUCCEEDED");
        clock.set(Instant.parse("2027-03-01T00:00:00Z"));

        int cleaned = cleaner.failInterruptedJobs();

        assertThat(cleaned).isEqualTo(2);
        JobView interrupted = jobs.find(queued).orElseThrow();
        assertThat(interrupted.status()).isEqualTo(JobStatus.FAILED);
        assertThat(interrupted.errorMessage()).isEqualTo("interrupted by restart");
        assertThat(interrupted.finishedAt()).isEqualTo(Instant.parse("2027-03-01T00:00:00Z"));
        assertThat(jobs.find(running).orElseThrow().status()).isEqualTo(JobStatus.FAILED);
        assertThat(jobs.find(succeeded).orElseThrow().status()).isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    void findsNothingForAnUnknownId() {
        assertThat(jobs.find(UUID.randomUUID())).isEmpty();
    }

    private double count(String type, String status) {
        Timer timer = meters.find("bpp.job.duration").tag("type", type).tag("status", status).timer();
        return timer == null ? 0 : timer.count();
    }

    private UUID insertJob(String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into job (id, type, status, requested_by, created_at, started_at)
                        values (:id, 'LOAD', :status, 'alice', :at, :at)
                        """)
                .param("id", id)
                .param("status", status)
                .param("at", TestClock.DEFAULT_INSTANT.minus(Duration.ofHours(1)).atOffset(ZoneOffset.UTC))
                .update();
        return id;
    }
}
