package com.example.bpp.integration.internal.domain;

import com.example.bpp.integration.internal.persistence.FeedCursorRepository;
import com.example.bpp.integration.internal.persistence.LoadBatchRepository;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.UserVisibleMessage;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The body of a load job: for each feed in order, fetch a page, run it as one batch, and go on until
 * there is nothing more or a batch does not end {@code APPLIED} ({@code docs/05-integration-batch.md}
 * section 4, "적재 한 번의 범위"). Runs on the job's virtual thread, outside any transaction.
 *
 * <p>Each batch is one span {@value #SPAN_NAME}, a child of the job's span, with the batch id, source and
 * feed as attributes ({@code docs/01-architecture.md} section 10). A batch that ends {@code FAILED}, or
 * whose processing throws, sets the span status to error with the exception class only.
 */
@Component
class LoadRunner {

    static final String MDC_LOAD_BATCH_ID = "loadBatchId";
    static final String RESULT_KEY = "loadBatchIds";
    static final String SPAN_NAME = "bpp.load.batch";
    static final AttributeKey<Long> BATCH_ID = AttributeKey.longKey("bpp.load.batch.id");
    static final AttributeKey<String> SOURCE = AttributeKey.stringKey("bpp.load.source");
    static final AttributeKey<String> FEED = AttributeKey.stringKey("bpp.load.feed");
    static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");

    private static final Logger log = LoggerFactory.getLogger(LoadRunner.class);

    private final JobOperator jobOperator;
    private final LoadJobFactory jobFactory;
    private final LoadBatchCompletion completion;
    private final LoadBatchRepository batches;
    private final FeedCursorRepository cursors;
    private final LoadMetrics metrics;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Tracer tracer;

    LoadRunner(JobOperator jobOperator, LoadJobFactory jobFactory, LoadBatchCompletion completion,
            LoadBatchRepository batches, FeedCursorRepository cursors, LoadMetrics metrics,
            PlatformTransactionManager transactionManager, Clock clock, OpenTelemetry openTelemetry) {
        this.jobOperator = jobOperator;
        this.jobFactory = jobFactory;
        this.completion = completion;
        this.batches = batches;
        this.cursors = cursors;
        this.metrics = metrics;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.tracer = openTelemetry.getTracer("com.example.bpp.integration");
    }

    /**
     * @return the job result {@code {"loadBatchIds": [...]}}, the batches in the order they were made
     * @throws LoadFailedException when a page cannot be fetched or a batch ends {@code FAILED}
     */
    Map<String, Object> run(JobContext job, SourceFeedClient client, List<Feed> feeds) {
        List<Long> batchIds = new ArrayList<>();
        feeds:
        for (Feed feed : feeds) {
            String cursor = client.usesCursor() ? cursors.find(client.source(), feed).orElse(null) : null;
            while (true) {
                Optional<FeedPage> page = fetch(client, feed, cursor);
                if (page.isEmpty()) {
                    continue feeds;
                }
                BatchResult result = runBatch(job, client, feed, page.get());
                batchIds.add(result.batch().id());
                switch (result.status()) {
                    case APPLIED -> { }
                    case FAILED -> throw new LoadFailedException(
                            "Load batch " + result.batch().id() + " failed: " + result.reason());
                    case RECON_FAILED, RECEIVING, STAGED -> {
                        log.warn("Load batch {} ended {}; the load stops here", result.batch().id(), result.status());
                        break feeds;
                    }
                }
                if (client.usesCursor()) {
                    String next = page.get().nextCursor();
                    if (next == null || next.equals(cursor)) {
                        continue feeds;
                    }
                    cursor = next;
                }
            }
        }
        return Map.of(RESULT_KEY, List.copyOf(batchIds));
    }

    private static Optional<FeedPage> fetch(SourceFeedClient client, Feed feed, String cursor) {
        try {
            return client.fetch(feed, cursor);
        } catch (RuntimeException e) {
            throw new LoadFailedException("Fetching " + client.source() + " " + feed + " failed: "
                    + UserVisibleMessage.describe(e), e);
        }
    }

    private BatchResult runBatch(JobContext job, SourceFeedClient client, Feed feed, FeedPage page) {
        Instant startedAt = clock.instant();
        Long id = transaction.execute(status -> batches.insertReceiving(client.source(), feed, job.jobId(), startedAt));
        BatchRun run = new BatchRun(id, client.source(), feed, page, startedAt);
        MDC.put(MDC_LOAD_BATCH_ID, String.valueOf(id));
        Span span = tracer.spanBuilder(SPAN_NAME)
                .setAttribute(BATCH_ID, id)
                .setAttribute(SOURCE, client.source().name())
                .setAttribute(FEED, feed.name())
                .startSpan();
        try (Scope _ = span.makeCurrent()) {
            log.info("Load batch {} started: {} {} from {}", id, client.source(), feed, page.origin());
            JobExecution execution = null;
            Throwable failure = null;
            try {
                execution = jobOperator.start(jobFactory.create(run), LoadJobFactory.parameters(id));
            } catch (Exception e) {
                failure = e;
                log.error("Load batch {} job could not run", id, e);
            }
            BatchResult result = completion.complete(job, run, execution, failure);
            metrics.finished(result.batch());
            if (result.status() == LoadStatus.FAILED) {
                span.setStatus(StatusCode.ERROR);
            }
            log.info("Load batch {} ended {}: received {}, applied {}, skipped {}, rejected {}{}", id,
                    result.status(), result.batch().receivedCount(), result.batch().appliedCount(),
                    result.batch().skippedCount(), result.batch().rejectedCount(),
                    result.reason() == null ? "" : " (" + result.reason() + ")");
            try {
                client.complete(feed, page, result.status());
            } catch (RuntimeException e) {
                throw new LoadFailedException("Load batch " + id + " ended " + result.status()
                        + " but the source could not be told: " + UserVisibleMessage.describe(e), e);
            }
            return result;
        } catch (RuntimeException e) {
            span.setAttribute(ERROR_TYPE, e.getClass().getName());
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally {
            span.end();
            MDC.remove(MDC_LOAD_BATCH_ID);
        }
    }
}
