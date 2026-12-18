package com.example.bpp.platform.internal.domain;

import com.example.bpp.platform.JobBody;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.platform.internal.persistence.JobRecordRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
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
 */
@Component
class JobRunner implements DisposableBean {

    static final String MDC_JOB_ID = "jobId";
    static final String DURATION_METRIC = "bpp.job.duration";

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(10);

    private final JobRecordRepository jobs;
    private final Clock clock;
    private final MeterRegistry meterRegistry;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    JobRunner(JobRecordRepository jobs, Clock clock, MeterRegistry meterRegistry) {
        this.jobs = jobs;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
    }

    void start(JobContext context, JobBody body) {
        executor.execute(() -> run(context, body));
    }

    private void run(JobContext context, JobBody body) {
        MDC.put(MDC_JOB_ID, context.jobId().toString());
        try {
            if (!jobs.markRunning(context.jobId(), clock.instant())) {
                log.warn("Job is no longer queued; not starting it");
                return;
            }
            log.info("Job {} started", context.type());
            Timer.Sample sample = Timer.start(meterRegistry);
            JobStatus outcome = execute(context, body);
            sample.stop(Timer.builder(DURATION_METRIC)
                    .description("Duration of asynchronous jobs")
                    .tag("type", context.type().name())
                    .tag("status", outcome.name())
                    .register(meterRegistry));
        } catch (RuntimeException e) {
            log.error("Job bookkeeping failed", e);
        } finally {
            MDC.remove(MDC_JOB_ID);
        }
    }

    private JobStatus execute(JobContext context, JobBody body) {
        try {
            Map<String, ?> result = body.run(context);
            jobs.markSucceeded(context.jobId(), result == null || result.isEmpty() ? null : result, clock.instant());
            log.info("Job {} succeeded", context.type());
            return JobStatus.SUCCEEDED;
        } catch (Throwable e) {
            // The full cause goes to the log only; the job keeps a text that may be shown to users.
            log.error("Job {} {} failed", context.type(), context.jobId(), e);
            jobs.markFailed(context.jobId(), UserVisibleMessage.describe(e), clock.instant());
            if (e instanceof VirtualMachineError error) {
                throw error;
            }
            return JobStatus.FAILED;
        }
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
