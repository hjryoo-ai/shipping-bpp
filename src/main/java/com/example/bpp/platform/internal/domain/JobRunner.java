package com.example.bpp.platform.internal.domain;

import com.example.bpp.platform.JobBody;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.platform.internal.persistence.JobRecordRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Runs job bodies on virtual threads and records their outcome. A failure is stored as
 * {@link UserVisibleMessage#describe(Throwable)} and logged with its stack trace and the job id
 * ({@code docs/01-architecture.md} section 5, "작업의 실패 사유").
 *
 * <p>Each run is one span {@value #SPAN_NAME}, a child of whatever span was current where the job was
 * handed over, so a job submitted by a request joins that request's trace ({@code docs/01-architecture.md}
 * section 10). A failed run sets the span status to error with the exception class only: the exception
 * message may hold internal details and is not recorded on the span.
 */
@Component
class JobRunner implements DisposableBean {

    static final String MDC_JOB_ID = "jobId";
    static final String DURATION_METRIC = "bpp.job.duration";
    static final String SPAN_NAME = "bpp.job";
    static final AttributeKey<String> JOB_ID = AttributeKey.stringKey("bpp.job.id");
    static final AttributeKey<String> JOB_TYPE = AttributeKey.stringKey("bpp.job.type");
    static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(10);

    private final JobRecordRepository jobs;
    private final Clock clock;
    private final MeterRegistry meterRegistry;
    private final Tracer tracer;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    JobRunner(JobRecordRepository jobs, Clock clock, MeterRegistry meterRegistry, OpenTelemetry openTelemetry) {
        this.jobs = jobs;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
        this.tracer = openTelemetry.getTracer("com.example.bpp.platform");
    }

    /** Hands the body to a virtual thread, carrying over the trace context of the calling thread. */
    void start(JobContext context, JobBody body) {
        executor.execute(Context.current().wrap(() -> run(context, body)));
    }

    private void run(JobContext context, JobBody body) {
        MDC.put(MDC_JOB_ID, context.jobId().toString());
        Span span = tracer.spanBuilder(SPAN_NAME)
                .setAttribute(JOB_ID, context.jobId().toString())
                .setAttribute(JOB_TYPE, context.type().name())
                .startSpan();
        try (Scope _ = span.makeCurrent()) {
            if (!jobs.markRunning(context.jobId(), clock.instant())) {
                log.warn("Job is no longer queued; not starting it");
                return;
            }
            log.info("Job {} started", context.type());
            Timer.Sample sample = Timer.start(meterRegistry);
            JobStatus outcome = execute(context, body, span);
            sample.stop(Timer.builder(DURATION_METRIC)
                    .description("Duration of asynchronous jobs")
                    .tag("type", context.type().name())
                    .tag("status", outcome.name())
                    .register(meterRegistry));
        } catch (RuntimeException e) {
            log.error("Job bookkeeping failed", e);
            markFailed(span, e);
        } finally {
            span.end();
            MDC.remove(MDC_JOB_ID);
        }
    }

    private JobStatus execute(JobContext context, JobBody body, Span span) {
        try {
            Map<String, ?> result = body.run(context);
            jobs.markSucceeded(context.jobId(), result == null || result.isEmpty() ? null : result, clock.instant());
            log.info("Job {} succeeded", context.type());
            return JobStatus.SUCCEEDED;
        } catch (Throwable e) {
            // The full cause goes to the log only; the job keeps a text that may be shown to users.
            log.error("Job {} {} failed", context.type(), context.jobId(), e);
            markFailed(span, e);
            jobs.markFailed(context.jobId(), UserVisibleMessage.describe(e), clock.instant());
            if (e instanceof VirtualMachineError error) {
                throw error;
            }
            return JobStatus.FAILED;
        }
    }

    /** Error status and exception class only; the message is not put on the span. */
    private static void markFailed(Span span, Throwable e) {
        span.setAttribute(ERROR_TYPE, e.getClass().getName());
        span.setStatus(StatusCode.ERROR);
    }

    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(SHUTDOWN_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
            log.warn("Interrupting jobs still running at shutdown");
            executor.shutdownNow();
        }
    }
}
