package com.example.bpp.platform.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.ClosePreconditionsFailedException;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Violation;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.RecordingSpanProcessor;
import com.example.bpp.support.TestClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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

    @Autowired
    RecordingSpanProcessor spans;

    @Autowired
    OpenTelemetry openTelemetry;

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

    /** docs/01-architecture.md section 5: the message of an unmarked exception is never stored. */
    @Test
    void failsTheJobWithAGenericTextForAnUnexpectedException() {
        JobView submitted = jobs.submit(JobType.OPTIMIZE_DEPLOYMENT, "alice", Map.of(), context -> {
            throw new IllegalStateException(SECRET_LOOKING_MESSAGE);
        });

        JobView done = awaiter.awaitTermination(submitted.id());

        assertThat(done.status()).isEqualTo(JobStatus.FAILED);
        assertThat(done.errorMessage()).isEqualTo("unexpected error (IllegalStateException), see the server log");
        assertThat(done.finishedAt()).isNotNull();
        assertThat(done.result()).isNull();
        assertThat(storedErrorMessage(submitted.id()))
                .isEqualTo(done.errorMessage())
                .doesNotContain("s3cr3t", "db.internal", "insert into");
    }

    @Test
    void usesTheExceptionTypeWhenThereIsNoMessage() {
        JobView done = awaiter.awaitTermination(jobs.submit(JobType.LOAD, "alice", Map.of(), context -> {
            throw new NullPointerException();
        }).id());

        assertThat(done.errorMessage()).isEqualTo("unexpected error (NullPointerException), see the server log");
    }

    @Test
    void failsTheJobWithTheMessageOfAnExceptionMarkedUserVisible() {
        JobView done = awaiter.awaitTermination(jobs.submit(JobType.OPTIMIZE_DEPLOYMENT, "alice", Map.of(), context -> {
            throw new VisibleFailure("Optimizer call failed after 1 attempt(s): 503 Service Unavailable",
                    new IllegalStateException(SECRET_LOOKING_MESSAGE));
        }).id());

        assertThat(done.status()).isEqualTo(JobStatus.FAILED);
        assertThat(done.errorMessage()).isEqualTo("Optimizer call failed after 1 attempt(s): 503 Service Unavailable");
    }

    @Test
    void failsTheJobWithTheDetailAndErrorsOfADomainException() {
        JobView notFound = awaiter.awaitTermination(jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of(), context -> {
            throw new NotFoundException("Plan version", 7);
        }).id());
        JobView preconditions = awaiter.awaitTermination(jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of(), context -> {
            throw new ClosePreconditionsFailedException(List.of(
                    Violation.at("2027-01", "load batch 7 is still running"),
                    Violation.of("no confirmed plan version")));
        }).id());

        assertThat(notFound.errorMessage()).isEqualTo("Plan version 7 not found");
        assertThat(preconditions.errorMessage()).isEqualTo(
                "close-preconditions-failed: 2027-01: load batch 7 is still running; no confirmed plan version");
    }

    /** The marker is looked for on the thrown exception only, not on its causes. */
    @Test
    void doesNotShowAMarkedExceptionWrappedInAnUnmarkedOne() {
        JobView done = awaiter.awaitTermination(jobs.submit(JobType.LOAD, "alice", Map.of(), context -> {
            throw new IllegalStateException(SECRET_LOOKING_MESSAGE, new VisibleFailure("visible", null));
        }).id());

        assertThat(done.errorMessage()).isEqualTo("unexpected error (IllegalStateException), see the server log");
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

    // Tracing, docs/01-architecture.md section 10

    static final AttributeKey<String> SPAN_JOB_ID = AttributeKey.stringKey("bpp.job.id");
    static final AttributeKey<String> SPAN_JOB_TYPE = AttributeKey.stringKey("bpp.job.type");
    static final AttributeKey<String> SPAN_ERROR_TYPE = AttributeKey.stringKey("error.type");

    @Test
    void endsOneSpanPerRunWithTheJobIdAndType() {
        AtomicReference<String> traceIdInBody = new AtomicReference<>();
        AtomicReference<String> mdcTraceId = new AtomicReference<>();

        JobView submitted = jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of("period", "2027-01"), context -> {
            traceIdInBody.set(Span.current().getSpanContext().getTraceId());
            mdcTraceId.set(MDC.get("traceId"));
            return Map.of();
        });
        assertThat(awaiter.awaitTermination(submitted.id()).status()).isEqualTo(JobStatus.SUCCEEDED);

        SpanData span = spans.awaitEnded("bpp.job", SPAN_JOB_ID, submitted.id().toString());
        assertThat(span.getKind()).isEqualTo(SpanKind.INTERNAL);
        assertThat(span.getAttributes().asMap()).containsOnlyKeys(SPAN_JOB_ID, SPAN_JOB_TYPE);
        assertThat(span.getAttributes().get(SPAN_JOB_TYPE)).isEqualTo("MONTH_END_CLOSE");
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
        assertThat(span.getParentSpanContext().isValid()).as("no span was current at submit").isFalse();
        // The body runs inside the span, and log lines in it carry the trace id.
        assertThat(traceIdInBody.get()).isEqualTo(span.getTraceId());
        assertThat(mdcTraceId.get()).isEqualTo(span.getTraceId());
    }

    @Test
    void endsTheSpanOfAFailedRunWithAnErrorStatusAndTheExceptionClassOnly() {
        JobView submitted = jobs.submit(JobType.OPTIMIZE_DEPLOYMENT, "alice", Map.of(), context -> {
            throw new IllegalStateException(SECRET_LOOKING_MESSAGE);
        });
        assertThat(awaiter.awaitTermination(submitted.id()).status()).isEqualTo(JobStatus.FAILED);

        SpanData span = spans.awaitEnded("bpp.job", SPAN_JOB_ID, submitted.id().toString());
        assertThat(span.hasEnded()).isTrue();
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(span.getStatus().getDescription()).isEmpty();
        assertThat(span.getAttributes().asMap()).containsOnlyKeys(SPAN_JOB_ID, SPAN_JOB_TYPE, SPAN_ERROR_TYPE);
        assertThat(span.getAttributes().get(SPAN_ERROR_TYPE)).isEqualTo("java.lang.IllegalStateException");
        assertThat(span.getEvents()).as("the exception, with its message, is not recorded").isEmpty();
        assertThat(span.toString()).doesNotContain("s3cr3t", "db.internal", "insert into");
    }

    @Test
    void continuesTheTraceThatWasCurrentWhenTheJobWasSubmitted() {
        Span request = openTelemetry.getTracer("test").spanBuilder("request").startSpan();
        JobView submitted;
        try (Scope _ = request.makeCurrent()) {
            submitted = jobs.submit(JobType.LOAD, "alice", Map.of(), context -> Map.of());
        } finally {
            request.end();
        }
        awaiter.awaitTermination(submitted.id());

        SpanData span = spans.awaitEnded("bpp.job", SPAN_JOB_ID, submitted.id().toString());
        assertThat(span.getTraceId()).isEqualTo(request.getSpanContext().getTraceId());
        assertThat(span.getParentSpanId()).isEqualTo(request.getSpanContext().getSpanId());
    }

    @Test
    void findsNothingForAnUnknownId() {
        assertThat(jobs.find(UUID.randomUUID())).isEmpty();
    }

    private String storedErrorMessage(UUID id) {
        return jdbc.sql("select error_message from job where id = :id").param("id", id).query(String.class).single();
    }

    static final String SECRET_LOOKING_MESSAGE =
            "insert into job values (1) failed at jdbc:postgresql://db.internal:5432/bpp?password=s3cr3t";

    static final class VisibleFailure extends RuntimeException implements UserVisibleMessage {

        VisibleFailure(String message, Throwable cause) {
            super(message, cause);
        }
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
