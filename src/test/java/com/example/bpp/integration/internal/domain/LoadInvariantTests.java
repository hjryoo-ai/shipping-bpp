package com.example.bpp.integration.internal.domain;

import static com.example.bpp.integration.LoadTestData.actual;
import static com.example.bpp.integration.LoadTestData.control;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.bpp.integration.LoadTestData;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.performance.ActualIngestion;
import com.example.bpp.performance.ActualRecord;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.LoadInProgressException;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** INV-L1 to INV-L6 ({@code docs/05-integration-batch.md} section 4) through real load jobs. */
@IntegrationTest
class LoadInvariantTests {

    static final String T1 = "2027-02-02T00:00:00Z";
    static final String T2 = "2027-02-03T00:00:00Z";

    @Autowired
    MockMvc mvc;

    @Autowired
    LoadService loads;

    @Autowired
    LoadRunner runner;

    @Autowired
    JobService jobs;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    BppProperties properties;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    ActualIngestion actualIngestion;

    @Autowired
    InterruptedLoadCleaner cleaner;

    @Autowired
    PlatformTransactionManager transactionManager;

    LoadTestData data;

    @BeforeEach
    void masterData() {
        data = new LoadTestData(properties, jdbc, vessels, trades);
        data.masterData();
    }

    // INV-L1

    @Test
    @DisplayName("INV-L1 건수가 대조값과 다르면 RECON_FAILED이고 반영 API를 한 번도 부르지 않는다")
    void aCountMismatchAppliesNothing() {
        data.writeFile("cargo", "actuals", "a", List.of(
                actual("k1", T1, "VOL_CEU", "100", null),
                actual("k2", T1, "VOL_CEU", "200", null)), control(3, "300"));

        JobView job = load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.batchStatuses()).containsExactly("RECON_FAILED");
        assertThat(data.count("actual_line")).isZero();
        assertThat(data.stagedRecords(1)).containsExactly("k1 RECEIVED", "k2 RECEIVED");
        assertThat(batchCounts(1)).isEqualTo("2 0 0 0 3");
    }

    @Test
    @DisplayName("INV-L1 대조값이 없거나 읽히지 않거나 합계가 없으면 대사 실패다")
    void missingOrUnreadableControlValuesFailReconciliation() {
        data.writeFile("cargo", "actuals", "a", List.of(actual("k1", T1, "VOL_CEU", "100", null)), control(1, null));
        data.writeFile("finance", "actuals", "b", List.of(actual("k2", T1, "VOL_CEU", "100", null)), "not json");

        load(SourceSystem.CARGO, Feed.ACTUALS);
        load(SourceSystem.FINANCE, Feed.ACTUALS);

        assertThat(data.batchStatuses()).containsExactly("RECON_FAILED", "RECON_FAILED");
        assertThat(data.count("actual_line")).isZero();
        assertThat(data.files("finance", "actuals", "failed")).containsExactly("b.ctl.json", "b.jsonl");
    }

    @Test
    @DisplayName("INV-L1 VOYAGES는 건수만 대조한다")
    void voyagesReconcileByCountOnly() {
        data.writeFile("ops", "voyages", "v", List.of(LoadTestData.voyage("V-1", "EU2701A")), control(1, null));

        load(SourceSystem.OPS, Feed.VOYAGES);

        assertThat(data.batchStatuses()).containsExactly("APPLIED");
        assertThat(data.count("voyage")).isEqualTo(1);
        assertThat(jdbc.sql("select staged_total is null from load_batch").query(Boolean.class).single()).isTrue();
    }

    @Test
    @DisplayName("INV-L1 건수와 합계는 깨진 레코드와 중복까지 받은 원본 전체로 대조한다")
    void reconciliationCoversEveryReceivedRecord() {
        data.writeFile("cargo", "actuals", "a", List.of(
                actual("k1", T1, "VOL_CEU", "100", null),
                "{not json",
                actual("k1", T2, "VOL_CEU", "150", null),
                "{\"sourceKey\":\"k3\",\"value\":\"7\"}",
                actual("k4", T1, "VOL_CEU", "12.5", null)), control(5, "269.5"));

        load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(data.batchStatuses()).containsExactly("APPLIED");
        assertThat(batchCounts(1)).isEqualTo("5 2 0 2 5");
        assertThat(jdbc.sql("select staged_total from load_batch").query(BigDecimal.class).single())
                .isEqualByComparingTo("269.5");
    }

    // INV-L2

    @Test
    @DisplayName("INV-L2 아직 시작하지 않은(QUEUED) 적재도 진행 중이므로 같은 원천과 피드의 새 요청은 409다")
    void aQueuedLoadBlocksAnotherOfTheSameSourceAndFeed() throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        List<JobView> submitted = transaction.execute(status -> {
            JobView queued = loads.start(SourceSystem.CARGO, Feed.ACTUALS, "alice");
            assertThat(queued.status()).isEqualTo(JobStatus.QUEUED);
            assertThatThrownBy(() -> loads.start(SourceSystem.CARGO, Feed.ACTUALS, "bob"))
                    .isInstanceOf(LoadInProgressException.class)
                    .hasMessage("A load of CARGO ACTUALS is already queued or running");
            try {
                String body = mvc.perform(post("/api/v1/integration/loads")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"source\":\"CARGO\",\"feed\":\"ACTUALS\"}")
                                .with(TestJwts.scopes("bpp.integration")))
                        .andExpect(ProblemMatchers.problem(409, "load-in-progress"))
                        .andReturn().getResponse().getContentAsString();
                OpenApiContract.assertMatchesResponse(body, "startLoad", 409);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            JobView otherSource = loads.start(SourceSystem.FINANCE, Feed.ACTUALS, "bob");
            assertThat(otherSource.status()).isEqualTo(JobStatus.QUEUED);
            return List.of(queued, otherSource);
        });

        assertThat(submitted).extracting(job -> awaiter.awaitTermination(job.id()).status())
                .containsOnly(JobStatus.SUCCEEDED);
        assertThat(awaiter.awaitTermination(loads.start(SourceSystem.CARGO, Feed.ACTUALS, "bob").id()).status())
                .as("the claim is released when the job ends")
                .isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("INV-L2 제출 트랜잭션이 롤백되면 점유도 풀린다")
    void aRolledBackSubmissionReleasesTheClaim() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> {
            loads.start(SourceSystem.CARGO, Feed.ACTUALS, "alice");
            status.setRollbackOnly();
        });

        assertThat(data.count("job")).isZero();
        assertThat(awaiter.awaitTermination(loads.start(SourceSystem.CARGO, Feed.ACTUALS, "bob").id()).status())
                .isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("INV-L2 DB는 같은 원천과 피드의 끝나지 않은 배치를 하나만 허용한다")
    void theDatabaseAllowsOneUnfinishedBatchPerSourceAndFeed() {
        insertBatch("CARGO", "ACTUALS", "RECEIVING");
        insertBatch("CARGO", "ACTUALS", "APPLIED");
        insertBatch("CARGO", "VOYAGES", "STAGED");
        insertBatch("FINANCE", "ACTUALS", "STAGED");

        assertThatThrownBy(() -> insertBatch("CARGO", "ACTUALS", "STAGED")).isInstanceOf(DuplicateKeyException.class);
    }

    // INV-L3

    @Test
    @DisplayName("INV-L3 한 배치 안의 같은 sourceKey는 updatedAt이 가장 늦은 것만 스테이징한다(같으면 뒤의 것)")
    void onlyTheLatestRecordOfAKeyIsStaged() {
        data.writeFile("cargo", "actuals", "a", List.of(
                actual("k1", T2, "VOL_CEU", "200", null),
                actual("k1", T1, "VOL_CEU", "100", null),
                actual("k2", T1, "VOL_CEU", "1", null),
                actual("k2", T1, "VOL_CEU", "2", null)), control(4, "303"));

        load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(data.batchStatuses()).containsExactly("APPLIED");
        assertThat(data.stagedRecords(1)).containsExactly("k1 APPLIED", "k2 APPLIED");
        assertThat(batchCounts(1)).isEqualTo("4 2 0 0 4");
        assertThat(jdbc.sql("select source_key || '=' || value from actual_line order by source_key")
                .query(String.class).list())
                .containsExactly("k1=200.0000", "k2=2.0000");
    }

    // INV-L4

    @Test
    @DisplayName("INV-L4 깨졌거나 필수 값이 없는 레코드는 INVALID_PAYLOAD로 남기고 나머지는 반영한다")
    void brokenRecordsAreRejectedAndTheRestIsApplied() {
        data.writeFile("cargo", "actuals", "a", List.of(
                actual("ok", T1, "VOL_CEU", "100", null),
                "this is not json",
                "[1, 2]",
                "{\"updatedAt\":\"" + T1 + "\",\"value\":\"1\"}",
                "{\"sourceKey\":\"bad-time\",\"updatedAt\":\"yesterday\"}",
                actual("bad-value", T1, "VOL_CEU", "12abc", null),
                actual("no-trade", T1, "VOL_CEU", "5", null).replace("\"KR-EU\"", "\"XX-YY\""),
                "{\"sourceKey\":\"no-period\",\"updatedAt\":\"" + T1 + "\",\"tradeCode\":\"KR-EU\"}",
                actual("#2", T1, "VOL_CEU", "1", null)), control(9, "107"));

        load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(data.batchStatuses()).containsExactly("APPLIED");
        assertThat(data.stagedRecords(1)).containsExactly(
                "ok APPLIED",
                "#2# REJECTED INVALID_PAYLOAD",
                "#3 REJECTED INVALID_PAYLOAD",
                "#4 REJECTED INVALID_PAYLOAD",
                "#5 REJECTED INVALID_PAYLOAD",
                "bad-value REJECTED INVALID_PAYLOAD",
                "no-trade REJECTED UNKNOWN_REFERENCE",
                "no-period REJECTED INVALID_PAYLOAD",
                "#2 APPLIED");
        assertThat(batchCounts(1)).isEqualTo("9 2 0 7 9");
        assertThat(data.count("actual_line")).isEqualTo(2);
        assertThat(jdbc.sql("select payload #>> '{}' from stg_record where source_key = '#2#'")
                .query(String.class).single())
                .as("the original line is kept as a JSON string")
                .isEqualTo("this is not json");
        assertThat(jdbc.sql("select reject_detail from stg_record where source_key = '#5'").query(String.class).single())
                .isEqualTo("updatedAt must be an ISO-8601 instant");
        assertThat(jdbc.sql("select reject_detail from stg_record where source_key = 'bad-value'")
                .query(String.class).single())
                .startsWith("value: ");
    }

    // INV-L5

    @Test
    @DisplayName("INV-L5 재시작으로 끊긴 배치의 파일을 다시 적재하면 반영된 레코드는 SKIPPED가 되고 나머지만 반영된다")
    void reloadingAfterAnInterruptedBatchGivesTheSameResult() {
        data.copyActualsFixture("cargo", "2027-02-02-cargo");
        // A previous process applied two records, then died with its batch STAGED and the file in place.
        insertBatch("CARGO", "ACTUALS", "STAGED");
        IngestOutcome first = actualIngestion.ingest("CARGO", new ActualRecord("c-eu-vol-1", Instant.parse(T1), false,
                Period.parse("2027-01"), "KR-EU", null, "VOL_CEU", new BigDecimal("5900"), null), 1);
        IngestOutcome second = actualIngestion.ingest("CARGO", new ActualRecord("c-eu-vol-2", Instant.parse(T1), false,
                Period.parse("2027-01"), "KR-EU", null, "VOL_CEU", new BigDecimal("5500"), null), 1);
        assertThat(List.of(first, second)).containsOnly(new IngestOutcome.Applied(true));

        assertThat(cleaner.failInterruptedBatches()).isEqualTo(1);
        JobView job = load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(job.result()).containsEntry("loadBatchIds", List.of(2));
        assertThat(data.batchStatuses()).containsExactly("FAILED", "APPLIED");
        assertThat(batchCounts(2)).isEqualTo("5 3 2 0 5");
        assertThat(data.count("actual_line")).isEqualTo(5);
    }

    // INV-L6

    @Test
    @DisplayName("INV-L6 커서는 배치가 APPLIED가 된 뒤에만 저장한다")
    void theCursorIsSavedOnlyForAnAppliedBatch() {
        StubFeedClient client = new StubFeedClient(SourceSystem.CARGO)
                .page(null, List.of(actual("k1", T1, "VOL_CEU", "100", null)), new FeedControl(1, new BigDecimal("100")), "c1")
                .page("c1", List.of(actual("k2", T1, "VOL_CEU", "5", null)), new FeedControl(1, new BigDecimal("6")), "c2");

        JobView job = run(client, List.of(Feed.ACTUALS));

        assertThat(job.result()).containsEntry("loadBatchIds", List.of(1, 2));
        assertThat(data.batchStatuses()).containsExactly("APPLIED", "RECON_FAILED");
        assertThat(cursor()).isEqualTo("c1");
        assertThat(client.completed).containsExactly(LoadStatus.APPLIED, LoadStatus.RECON_FAILED);

        StubFeedClient next = new StubFeedClient(SourceSystem.CARGO);
        run(next, List.of(Feed.ACTUALS));

        assertThat(next.requestedCursors).as("the next load starts after the last applied batch").containsExactly("c1");
    }

    @Test
    @DisplayName("INV-L6 커서가 바뀌는 동안 다음 페이지를 받고, 빈 페이지에서 멈춘다")
    void followsTheCursorUntilAnEmptyPage() {
        StubFeedClient client = new StubFeedClient(SourceSystem.CARGO)
                .page(null, List.of(actual("k1", T1, "VOL_CEU", "100", null)), new FeedControl(1, new BigDecimal("100")), "c1")
                .page("c1", List.of(actual("k2", T1, "VOL_CEU", "5", null)), new FeedControl(1, new BigDecimal("5")), "c2");

        JobView job = run(client, List.of(Feed.ACTUALS));

        assertThat(job.result()).containsEntry("loadBatchIds", List.of(1, 2));
        assertThat(client.requestedCursors).containsExactly("null", "c1", "c2");
        assertThat(cursor()).isEqualTo("c2");
    }

    // Other outcomes

    @Test
    void loadsEveryReadyFileByNameAndLeavesAFileWithoutControlValues() {
        data.writeFile("cargo", "actuals", "2027-02-02-b", List.of(actual("k2", T1, "VOL_CEU", "2", null)), control(1, "2"));
        data.writeFile("cargo", "actuals", "2027-02-02-a", List.of(actual("k1", T1, "VOL_CEU", "1", null)), control(1, "1"));
        data.writeFile("cargo", "actuals", "2027-02-02-c", List.of(actual("k3", T1, "VOL_CEU", "3", null)), null);

        JobView job = load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(job.result()).containsEntry("loadBatchIds", List.of(1, 2));
        assertThat(data.stagedRecords(1)).containsExactly("k1 APPLIED");
        assertThat(data.stagedRecords(2)).containsExactly("k2 APPLIED");
        assertThat(data.files("cargo", "actuals", "")).containsExactly("2027-02-02-c.jsonl");
    }

    @Test
    void aBatchThatIsNotAppliedStopsTheLoad() {
        data.writeFile("cargo", "actuals", "a", List.of(actual("k1", T1, "VOL_CEU", "1", null)), control(1, "2"));
        data.writeFile("cargo", "actuals", "b", List.of(actual("k2", T1, "VOL_CEU", "2", null)), control(1, "2"));

        JobView job = load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(job.result()).containsEntry("loadBatchIds", List.of(1));
        assertThat(data.files("cargo", "actuals", "")).containsExactly("b.ctl.json", "b.jsonl");
    }

    @Test
    void aBatchThatCannotBeStagedEndsFailedAndFailsTheJob() {
        data.writeFile("cargo", "actuals", "a", List.of(actual("k1", T1, "VOL_CEU", "1", null)),
                control(1, "100000000000000000000000"));

        JobView job = load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        // The database error (SQL and the value) stays in the log; docs/01-architecture.md section 5.
        assertThat(job.errorMessage())
                .isEqualTo("Load batch 1 failed: unexpected error (DataIntegrityViolationException), see the server log");
        assertThat(data.batchStatuses()).containsExactly("FAILED");
        assertThat(data.count("stg_record")).as("the staging transaction rolled back").isZero();
        assertThat(data.files("cargo", "actuals", "failed")).containsExactly("a.ctl.json", "a.jsonl");
    }

    @Test
    void loadsFxRatesWithTheRateTotal() {
        jdbc.sql("insert into fx_rate_set (code) values ('FY2027-BUDGET')").update();
        StubFeedClient client = new StubFeedClient(SourceSystem.MARKET).page(null, List.of(
                "{\"sourceKey\":\"FY2027-BUDGET/2027-01/EUR\",\"updatedAt\":\"" + T1 + "\",\"fxRateSetCode\":\"FY2027-BUDGET\","
                        + "\"period\":\"2027-01\",\"currency\":\"EUR\",\"rateToUsd\":\"1.10000000\"}",
                "{\"sourceKey\":\"FY2027-BUDGET/2027-01/KRW\",\"updatedAt\":\"" + T1 + "\",\"fxRateSetCode\":\"FY2027-BUDGET\","
                        + "\"period\":\"2027-01\",\"currency\":\"KRW\",\"rateToUsd\":\"0.00070000\"}"),
                new FeedControl(2, new BigDecimal("1.1007")), null);

        run(client, List.of(Feed.FX_RATES));

        assertThat(data.batchStatuses()).containsExactly("APPLIED");
        assertThat(jdbc.sql("select currency || '=' || rate_to_usd from fx_rate order by currency").query(String.class).list())
                .containsExactly("EUR=1.10000000", "KRW=0.00070000");
    }

    @Test
    void recordsTheAuditEntryAndTheMetricsOfABatch(@Autowired io.micrometer.core.instrument.MeterRegistry registry) {
        double before = registry.counter(LoadMetrics.RECORDS, "source", "CARGO", "feed", "ACTUALS", "outcome", "APPLIED").count();
        data.writeFile("cargo", "actuals", "a", List.of(actual("k1", T1, "VOL_CEU", "1", null)), control(1, "1"));

        JobView job = load(SourceSystem.CARGO, Feed.ACTUALS);

        assertThat(jdbc.sql("""
                        select actor || ' ' || action || ' ' || entity_type || ' ' || entity_id || ' '
                               || (detail ->> 'status') || ' ' || (detail ->> 'appliedCount') || ' ' || (detail ->> 'jobId')
                        from audit_log
                        """).query(String.class).single())
                .isEqualTo("test-user LOAD_BATCH_FINISHED load_batch 1 APPLIED 1 " + job.id());
        assertThat(registry.counter(LoadMetrics.RECORDS, "source", "CARGO", "feed", "ACTUALS", "outcome", "APPLIED").count())
                .isEqualTo(before + 1);
    }

    private JobView load(SourceSystem source, Feed feed) {
        return awaiter.awaitTermination(loads.start(source, feed, "test-user").id());
    }

    private JobView run(SourceFeedClient client, List<Feed> feeds) {
        UUID id = jobs.submit(JobType.LOAD, "test-user", Map.of(), context -> runner.run(context, client, feeds)).id();
        return awaiter.awaitTermination(id);
    }

    private void insertBatch(String source, String feed, String status) {
        jdbc.sql("insert into load_batch (source_system, feed, status) values (:source, :feed, :status)")
                .param("source", source)
                .param("feed", feed)
                .param("status", status)
                .update();
    }

    /** {@code received applied skipped rejected control_count} of a batch. */
    private String batchCounts(long id) {
        return jdbc.sql("""
                        select received_count || ' ' || applied_count || ' ' || skipped_count || ' ' || rejected_count
                               || ' ' || coalesce(control_count::text, '-')
                        from load_batch where id = :id
                        """)
                .param("id", id)
                .query(String.class)
                .single();
    }

    private String cursor() {
        return jdbc.sql("select cursor_value from feed_cursor where source_system = 'CARGO' and feed = 'ACTUALS'")
                .query(String.class)
                .single();
    }
}
