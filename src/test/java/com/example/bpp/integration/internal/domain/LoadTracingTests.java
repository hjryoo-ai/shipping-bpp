package com.example.bpp.integration.internal.domain;

import static com.example.bpp.integration.LoadTestData.actual;
import static com.example.bpp.integration.LoadTestData.control;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.integration.LoadTestData;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.RecordingSpanProcessor;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** The span of each load batch ({@code docs/01-architecture.md} section 10). */
@IntegrationTest
class LoadTracingTests {

    static final AttributeKey<String> JOB_ID = AttributeKey.stringKey("bpp.job.id");
    static final AttributeKey<Long> BATCH_ID = AttributeKey.longKey("bpp.load.batch.id");
    static final AttributeKey<String> SOURCE = AttributeKey.stringKey("bpp.load.source");
    static final AttributeKey<String> FEED = AttributeKey.stringKey("bpp.load.feed");
    static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");
    static final String T1 = "2027-02-02T00:00:00Z";

    @Autowired
    LoadService loads;

    @Autowired
    LoadRunner runner;

    @Autowired
    JobService jobs;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    RecordingSpanProcessor spans;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    BppProperties properties;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    LoadTestData data;

    @BeforeEach
    void masterData() {
        data = new LoadTestData(properties, jdbc, vessels, trades);
        data.masterData();
    }

    @Test
    void endsOneSpanPerBatchInsideTheJobSpanWithTheBatchIdSourceAndFeed() {
        StubFeedClient client = new StubFeedClient(SourceSystem.CARGO)
                .page(null, List.of(actual("k1", T1, "VOL_CEU", "100", null)), new FeedControl(1, new BigDecimal("100")), "c1")
                .page("c1", List.of(actual("k2", T1, "VOL_CEU", "5", null)), new FeedControl(1, new BigDecimal("6")), "c2");

        UUID id = jobs.submit(JobType.LOAD, "test-user", Map.of(), context -> runner.run(context, client, List.of(Feed.ACTUALS))).id();
        assertThat(awaiter.awaitTermination(id).status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.batchStatuses()).containsExactly("APPLIED", "RECON_FAILED");

        SpanData job = spans.awaitEnded("bpp.job", JOB_ID, id.toString());
        SpanData applied = spans.awaitEnded("bpp.load.batch", BATCH_ID, 1L);
        SpanData reconFailed = spans.awaitEnded("bpp.load.batch", BATCH_ID, 2L);

        for (SpanData batch : List.of(applied, reconFailed)) {
            assertThat(batch.getTraceId()).isEqualTo(job.getTraceId());
            assertThat(batch.getParentSpanId()).isEqualTo(job.getSpanId());
            assertThat(batch.getAttributes().asMap()).containsOnlyKeys(BATCH_ID, SOURCE, FEED);
            assertThat(batch.getAttributes().get(SOURCE)).isEqualTo("CARGO");
            assertThat(batch.getAttributes().get(FEED)).isEqualTo("ACTUALS");
            assertThat(batch.getEvents()).isEmpty();
        }
        // RECON_FAILED is a business outcome, not an error (docs/05-integration-batch.md section 4, "작업 결과").
        assertThat(applied.getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
        assertThat(reconFailed.getStatus().getStatusCode()).isEqualTo(StatusCode.UNSET);
    }

    @Test
    void aJobSubmittedByARequestJoinsTheTraceOfThatRequest() throws Exception {
        data.writeFile("cargo", "actuals", "a", List.of(actual("k1", T1, "VOL_CEU", "1", null)), control(1, "1"));

        UUID id = LoadTestData.startLoad(mvc, "CARGO", "ACTUALS");
        assertThat(awaiter.awaitTermination(id).status()).isEqualTo(JobStatus.SUCCEEDED);

        SpanData job = spans.awaitEnded("bpp.job", JOB_ID, id.toString());
        SpanData batch = spans.awaitEnded("bpp.load.batch", BATCH_ID, 1L);
        // The job span's parent is the span current at submit (Spring Security's "secured request"),
        // whose root is the server span of the request.
        List<SpanData> ancestors = ancestors(job);
        assertThat(ancestors).as("the spans above the job span").isNotEmpty();
        SpanData root = ancestors.getLast();
        assertThat(root.getKind()).isEqualTo(SpanKind.SERVER);
        assertThat(root.getName()).isEqualTo("http post /api/v1/integration/loads");
        assertThat(root.getParentSpanContext().isValid()).isFalse();
        assertThat(job.getTraceId()).isEqualTo(root.getTraceId()).isEqualTo(batch.getTraceId());
        assertThat(batch.getParentSpanId()).isEqualTo(job.getSpanId());
    }

    @Test
    void endsTheSpanOfAFailedBatchAndItsJobWithAnErrorStatusButNoMessage() {
        data.writeFile("cargo", "actuals", "a", List.of(actual("k1", T1, "VOL_CEU", "1", null)),
                control(1, "100000000000000000000000"));

        JobView done = awaiter.awaitTermination(loads.start(SourceSystem.CARGO, Feed.ACTUALS, "test-user").id());
        assertThat(done.status()).isEqualTo(JobStatus.FAILED);

        SpanData batch = spans.awaitEnded("bpp.load.batch", BATCH_ID, 1L);
        assertThat(batch.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(batch.getStatus().getDescription()).isEmpty();
        assertThat(batch.getAttributes().asMap()).containsOnlyKeys(BATCH_ID, SOURCE, FEED);
        assertThat(batch.getEvents()).isEmpty();

        SpanData job = spans.awaitEnded("bpp.job", JOB_ID, done.id().toString());
        assertThat(batch.getParentSpanId()).isEqualTo(job.getSpanId());
        assertThat(job.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(job.getStatus().getDescription()).isEmpty();
        assertThat(job.getAttributes().get(ERROR_TYPE)).isEqualTo(LoadFailedException.class.getName());
        assertThat(job.getEvents()).isEmpty();
    }

    /** The ended spans above this one, nearest first. */
    private List<SpanData> ancestors(SpanData span) {
        List<SpanData> ended = spans.ended();
        List<SpanData> found = new ArrayList<>();
        Optional<SpanData> parent = parentOf(span, ended);
        while (parent.isPresent()) {
            found.add(parent.get());
            parent = parentOf(parent.get(), ended);
        }
        return List.copyOf(found);
    }

    private static Optional<SpanData> parentOf(SpanData span, List<SpanData> ended) {
        if (!span.getParentSpanContext().isValid()) {
            return Optional.empty();
        }
        return ended.stream().filter(candidate -> candidate.getSpanId().equals(span.getParentSpanId())).findFirst();
    }
}
