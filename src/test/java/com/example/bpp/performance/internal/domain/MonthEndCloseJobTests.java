package com.example.bpp.performance.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.integration.LoadTestData;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.performance.CloseTestData;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.ClosePreconditionsFailedException;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The close job's transaction, its failure handling (INV-C6) and its races with loads and with a second
 * request of the same month. Failures are injected without changing the application context: a trigger
 * created and always dropped by the test, or a lock held by the test on its own connection.
 */
@IntegrationTest
class MonthEndCloseJobTests {

    private static final Period JANUARY = Period.of(2027, 1);
    private static final Duration LOCK_WAIT_TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    PlanVersions planVersions;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    MonthEndCloseJob closeJob;

    @Autowired
    MeterRegistry meters;

    @Autowired
    BppProperties properties;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    CloseTestData data;
    long version;

    @BeforeEach
    void golden() {
        data = new CloseTestData(jdbc, dataSource, planVersions);
        version = data.goldenConfirmed();
    }

    @Test
    @DisplayName("INV-C6 스냅샷 저장 중 실패하면 스냅샷이 남지 않고 월이 다시 열리며 작업은 FAILED이고 다시 마감할 수 있다")
    void aFailureWhileWritingTheSnapshotLeavesNothingAndReopensTheMonth() throws Exception {
        double failuresBefore = closeTimer("FAILED");
        JobView failed;
        try {
            jdbc.sql("""
                    create function test_reject_close_kpi() returns trigger language plpgsql as $$
                    begin
                        raise exception 'injected failure';
                    end
                    $$""").update();
            jdbc.sql("""
                    create trigger test_reject_close_kpi before insert on close_kpi
                    for each row execute function test_reject_close_kpi()""").update();

            failed = awaiter.awaitTermination(CloseTestData.startClose(mvc, "2027-01", version));
        } finally {
            jdbc.sql("drop trigger if exists test_reject_close_kpi on close_kpi").update();
            jdbc.sql("drop function if exists test_reject_close_kpi()").update();
        }

        assertThat(failed.status()).isEqualTo(JobStatus.FAILED);
        assertThat(failed.errorMessage()).matches(
                "Month-end close of 2027-01 failed and the period was reopened: unexpected error \\(\\w+\\), see the server log");
        assertThat(failed.errorMessage()).doesNotContain("injected", "close_kpi", "insert");
        assertThat(data.count("close_variance")).as("close_variance was written before close_kpi failed").isZero();
        assertThat(data.count("close_kpi")).isZero();
        assertThat(data.count("period_close")).isZero();
        assertThat(jdbc.sql("select count(*) from audit_log where action = 'PERIOD_CLOSED'").query(Long.class).single())
                .isZero();
        assertThat(CloseTestData.closing(mvc, "2027-01")).contains("\"status\":\"OPEN\"");
        assertThat(closeTimer("FAILED")).isEqualTo(failuresBefore + 1);

        JobView again = awaiter.awaitTermination(CloseTestData.startClose(mvc, "2027-01", version));

        assertThat(again.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.count("close_variance")).isEqualTo(17);
        assertThat(data.count("close_kpi")).isEqualTo(18);
    }

    @Test
    @DisplayName("INV-C4 작업은 CLOSING 커밋 뒤, 스냅샷 계산 전에 적재 배치를 다시 확인하고 걸리면 월을 다시 연다")
    void theJobChecksLoadsAgainBeforeTheSnapshotAndReopensTheMonth() {
        // The request passed; then a load that had started before the CLOSING row committed shows up.
        UUID jobId = data.runningCloseJob();
        data.closeRow("2027-01", "CLOSING", version, jobId);
        long staged = data.batch("CARGO", "ACTUALS", "STAGED");
        JobContext context = new JobContext(jobId, JobType.MONTH_END_CLOSE, CloseTestData.PLANNER);

        assertThatThrownBy(() -> closeJob.run(context, JANUARY, version))
                .isInstanceOf(ClosePreconditionsFailedException.class)
                .satisfies(e -> assertThat(UserVisibleMessage.describe(e)).isEqualTo(
                        "Period 2027-01 cannot be closed: load batch " + staged + " (CARGO ACTUALS) is still STAGED"));

        assertThat(data.count("period_close")).isZero();
        assertThat(data.count("close_variance")).isZero();
        assertThat(data.count("close_kpi")).isZero();
    }

    @Test
    @DisplayName("INV-C6 재확인을 통과하면 작업이 자기 CLOSING 줄을 CLOSED로 바꾼다")
    void theJobClosesItsOwnClosingRow() {
        UUID jobId = data.runningCloseJob();
        data.closeRow("2027-01", "CLOSING", version, jobId);

        var result = closeJob.run(new JobContext(jobId, JobType.MONTH_END_CLOSE, "closer-2"), JANUARY, version);

        assertThat(result).containsEntry("varianceRows", 17).containsEntry("kpiRows", 18);
        assertThat(jdbc.sql("select status || ' ' || closed_by from period_close").query(String.class).single())
                .isEqualTo("CLOSED closer-2");
    }

    @Test
    @DisplayName("INV-C6 마감 중(CLOSING)인 월의 실적 파일 적재는 REJECTED(PERIOD_CLOSED)이고 마감은 그대로 끝난다")
    void actualsAreRejectedWhileTheMonthIsClosing() throws Exception {
        LoadTestData loads = new LoadTestData(properties, jdbc, vessels, trades);
        UUID closeJobId;
        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try {
                try (Statement statement = blocker.createStatement()) {
                    statement.execute("lock table close_variance in exclusive mode");
                }
                closeJobId = CloseTestData.startClose(mvc, "2027-01", version);
                // The job passed its checks and waits to write the snapshot: the month is CLOSING.
                awaitLockWait("insert into close_variance");
                assertThat(CloseTestData.closing(mvc, "2027-01")).contains("\"status\":\"CLOSING\"");

                loads.copyActualsFixture("cargo", "2027-02-02-cargo");
                JobView load = awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

                assertThat(load.status()).isEqualTo(JobStatus.SUCCEEDED);
                assertThat(jdbc.sql("select status || ' ' || reject_reason from stg_record").query(String.class).list())
                        .hasSize(5).containsOnly("REJECTED PERIOD_CLOSED");
            } finally {
                blocker.rollback();
            }
        }

        assertThat(awaiter.awaitTermination(closeJobId).status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.count("close_variance")).isEqualTo(17);
        assertThat(CloseTestData.closing(mvc, "2027-01")).contains("\"status\":\"CLOSED\"");
    }

    @Test
    @DisplayName("INV-C1 같은 월의 마감 요청이 동시에 검사를 통과하면 하나만 202이고 다른 하나는 409다")
    void ofTwoConcurrentRequestsOnlyTheFirstInsertWins() throws Exception {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try (Connection first = dataSource.getConnection()) {
            first.setAutoCommit(false);
            try {
                // The first request's CLOSING row, not yet committed: the second request does not see it.
                try (PreparedStatement insert = first.prepareStatement("""
                        insert into period_close (period, status, plan_version_id) values (date '2027-01-01', 'CLOSING', ?)
                        """)) {
                    insert.setLong(1, version);
                    insert.executeUpdate();
                }
                Future<MvcResult> second = executor.submit(() -> mvc.perform(
                                CloseTestData.closeRequest("2027-01", version).with(TestJwts.scopes("bpp.close")))
                        .andReturn());
                awaitLockWait("insert into period_close");
                first.commit();

                MvcResult result = second.get(10, TimeUnit.SECONDS);
                ProblemMatchers.problem(409, "period-closed").match(result);
                assertThat(result.getResponse().getContentAsString())
                        .contains("Period 2027-01 is being closed or is already closed");
            } finally {
                first.rollback();
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(data.count("job")).as("the losing request's job row was rolled back").isZero();
        assertThat(jdbc.sql("select job_id is null from period_close").query(Boolean.class).single()).isTrue();
    }

    /** Waits until another backend waits for a lock while running a statement that contains {@code sql}. */
    private void awaitLockWait(String sql) {
        long deadline = System.nanoTime() + LOCK_WAIT_TIMEOUT.toNanos();
        while (true) {
            long waiting = jdbc.sql("""
                            select count(*) from pg_stat_activity
                            where wait_event_type = 'Lock' and query ilike '%' || :sql || '%'
                              and pid <> pg_backend_pid()
                            """)
                    .param("sql", sql)
                    .query(Long.class)
                    .single();
            if (waiting > 0) {
                return;
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError("No statement '" + sql + "' waited for a lock within " + LOCK_WAIT_TIMEOUT);
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    private double closeTimer(String status) {
        Timer timer = meters.find(MonthEndCloseJob.DURATION_METRIC).tag("status", status).timer();
        return timer == null ? 0 : timer.count();
    }
}
