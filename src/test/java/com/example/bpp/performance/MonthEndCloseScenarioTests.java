package com.example.bpp.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.integration.LoadTestData;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.performance.internal.domain.KpiCode;
import com.example.bpp.planning.NewPlanVersion;
import com.example.bpp.planning.PlanVersionType;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobView;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * The M5 completion scenario: the golden month 2027-01 closed through {@code POST /closings/2027-01} and
 * the job, the snapshot against {@code docs/06-testing.md} section 3, and the variance and KPI queries
 * read from the snapshot afterwards (INV-C7).
 */
@IntegrationTest
class MonthEndCloseScenarioTests {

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
    MeterRegistry meters;

    @Autowired
    BppProperties properties;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    CloseTestData data;

    @BeforeEach
    void setUp() {
        data = new CloseTestData(jdbc, dataSource, planVersions);
    }

    @Test
    void closingTheGoldenMonthFreezesTheDocumentedFigures() throws Exception {
        long version = data.goldenConfirmed();
        double closesBefore = closeTimer("SUCCEEDED");

        JobView job = close("2027-01", version);

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(job.errorMessage()).isNull();
        assertThat(job.result()).containsEntry("period", "2027-01").containsEntry("varianceRows", 17)
                .containsEntry("kpiRows", 18);
        assertThat(((Number) job.result().get("planVersionId")).longValue()).isEqualTo(version);

        assertThat(frozenVariance()).isEqualTo(GoldenPerformanceScenarioTests.GOLDEN_VARIANCE.stream()
                .map(row -> String.join(" ", List.of(row.split(" ")).subList(0, 4)))
                .toList());
        List<String> expectedKpis = new ArrayList<>();
        GoldenPerformanceScenarioTests.GOLDEN_KPIS_ALL.forEach(row -> expectedKpis.add("ALL " + row));
        GoldenPerformanceScenarioTests.GOLDEN_KPIS_EU.forEach(row -> expectedKpis.add("KR-EU " + row));
        GoldenPerformanceScenarioTests.GOLDEN_KPIS_NA.forEach(row -> expectedKpis.add("KR-NA " + row));
        assertThat(frozenKpis()).isEqualTo(expectedKpis);

        String closing = CloseTestData.closing(mvc, "2027-01");
        assertThat(closing).isEqualTo("{\"period\":\"2027-01\",\"status\":\"CLOSED\",\"planVersionId\":" + version
                + ",\"closedBy\":\"test-user\",\"closedAt\":\"2027-02-03T01:00:00Z\"}");
        OpenApiContract.assertMatchesResponse(closing, "getClosing", 200);

        assertThat(jdbc.sql("""
                        select actor || ' ' || entity_type || ' ' || entity_id || ' ' || detail::text from audit_log
                        where action = 'PERIOD_CLOSED'
                        """).query(String.class).single())
                .isEqualTo("test-user period_close 2027-01 {\"jobId\": \"" + job.id() + "\", \"kpiRows\": 18, "
                        + "\"varianceRows\": 17, \"planVersionId\": " + version + "}");
        assertThat(closeTimer("SUCCEEDED")).isEqualTo(closesBefore + 1);
    }

    @Test
    @DisplayName("INV-C7 마감 뒤 같은 차이·지표 조회의 응답이 마감 전과 문자열까지 같고 스냅샷에서 나온다")
    void queriesOfTheClosedMonthAnswerTheSameFromTheSnapshot() throws Exception {
        long version = data.goldenConfirmed();
        // A trade without lines in the month has no snapshot rows: empty before and after, like an open month.
        jdbc.sql("""
                insert into trade (code, name, origin_region, destination_region, round_voyage_days)
                values ('KR-AS', 'Korea to Asia', 'KOREA', 'ASIA', 20)
                """).update();
        List<String> before = queries(version, "2027-01", "2027-01");

        close("2027-01", version);
        List<String> after = queries(version, "2027-01", "2027-01");

        assertThat(after).isEqualTo(before);
        assertThat(after.subList(5, 7)).containsExactly("[]", "[]");
        assertThat(after.getFirst()).startsWith("[{\"period\":\"2027-01\",\"tradeCode\":\"KR-EU\",\"accountCode\":\"VOL_CEU\"");

        // The source tables change behind the snapshot; the closed month does not.
        jdbc.sql("update actual_line set value = value + 1000").update();
        jdbc.sql("delete from actual_line where source_key = 'f-na-canal-1'").update();

        assertThat(queries(version, "2027-01", "2027-01")).isEqualTo(before);
    }

    @Test
    @DisplayName("INV-C7 마감된 월은 다시 마감되지 않고 스냅샷은 그대로다")
    void theSnapshotDoesNotChangeAfterTheClose() throws Exception {
        long version = data.goldenConfirmed();
        close("2027-01", version);
        List<String> variance = frozenVariance();
        List<String> kpis = frozenKpis();

        mvc.perform(CloseTestData.closeRequest("2027-01", version).with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(409, "period-closed"));

        assertThat(frozenVariance()).isEqualTo(variance);
        assertThat(frozenKpis()).isEqualTo(kpis);
    }

    @Test
    @DisplayName("INV-C7 열린 월과 닫힌 월이 섞인 범위는 월별로 출처를 나누고 순서와 모양은 같다")
    void aRangeOfOpenAndClosedMonthsReadsEachMonthFromItsSource() throws Exception {
        long version = data.goldenDraft();
        PerformanceTestData lines = data.performance();
        lines.planLine(version, "2027-02", "KR-EU", "VOL_CEU", "1000", null);
        lines.planLine(version, "2027-02", "KR-EU", "CAP_CEU", "1500", null);
        lines.actualLine("feb-vol", "2027-02", "KR-EU", "VOL_CEU", "900", null, null);
        lines.actualLine("dec-vol", "2026-12", "KR-NA", "VOL_CEU", "700", null, null);
        planVersions.confirm(version, CloseTestData.PLANNER);
        List<String> before = queries(version, "2026-12", "2027-02");
        List<String> januaryBefore = queries(version, "2027-01", "2027-01");

        close("2027-01", version);

        // open 2026-12, closed 2027-01, open 2027-02: three runs, joined in month order.
        assertThat(queries(version, "2026-12", "2027-02")).isEqualTo(before);
        assertThat(before.getFirst()).contains("\"period\":\"2026-12\"").contains("\"period\":\"2027-02\"");

        jdbc.sql("update actual_line set value = value + 1").update();
        String variance = queries(version, "2026-12", "2027-02").getFirst();

        assertThat(variance).contains("{\"period\":\"2026-12\",\"tradeCode\":\"KR-NA\",\"accountCode\":\"VOL_CEU\","
                + "\"planValue\":\"0.00\",\"actualValue\":\"701.00\",\"variance\":\"701.00\",\"variancePct\":null}");
        assertThat(variance).contains("{\"period\":\"2027-02\",\"tradeCode\":\"KR-EU\",\"accountCode\":\"VOL_CEU\","
                + "\"planValue\":\"1000.00\",\"actualValue\":\"901.00\",\"variance\":\"-99.00\",\"variancePct\":\"-9.90\"}");
        assertThat(variance).contains(januaryBefore.getFirst().substring(1, januaryBefore.getFirst().length() - 1));
    }

    @Test
    @DisplayName("INV-C7 섞인 범위의 환율 누락은 열린 월들의 것을 월 순서로 모두 담는다")
    void missingRatesOfSeveralOpenRunsAreReportedTogether() throws Exception {
        long version = data.goldenConfirmed();
        close("2027-01", version);
        data.performance().actualLine("feb-chf", "2027-02", "KR-EU", "COST_PORT", "10", "CHF", null);
        data.performance().actualLine("dec-jpy", "2026-12", "KR-EU", "COST_PORT", "10", "JPY", null);

        mvc.perform(get("/api/v1/performance/variance").param("planVersionId", Long.toString(version))
                        .param("from", "2026-12").param("to", "2027-02").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(422, "fx-rate-missing"))
                .andExpect(MockMvcResultMatchers.content().json("""
                        {"errors":[{"message":"No FX rate for JPY in 2026-12"},{"message":"No FX rate for CHF in 2027-02"}]}
                        """, JsonCompareMode.LENIENT))
                .andExpect(MockMvcResultMatchers.jsonPath("$.errors.length()").value(2));
    }

    @Test
    @DisplayName("INV-C7 닫힌 월을 다른 계획 버전으로 조회하면 현재 수치로 계산한다")
    void anotherPlanVersionReadsAClosedMonthFromTheCurrentLines() throws Exception {
        long version = data.goldenConfirmed();
        long copy = planVersions.create(new NewPlanVersion("FY2027-BUDGET-V2", PlanVersionType.BUDGET, 2027, version,
                null, null), CloseTestData.PLANNER).id();
        close("2027-01", version);
        List<String> frozen = queries(version, "2027-01", "2027-01");
        assertThat(queries(copy, "2027-01", "2027-01")).isEqualTo(frozen);

        jdbc.sql("update actual_line set value = value + 1000 where source_key = 'c-eu-vol-1'").update();

        assertThat(queries(version, "2027-01", "2027-01")).isEqualTo(frozen);
        assertThat(queries(copy, "2027-01", "2027-01").getFirst()).contains(
                "{\"period\":\"2027-01\",\"tradeCode\":\"KR-EU\",\"accountCode\":\"VOL_CEU\",\"planValue\":\"12000.00\","
                        + "\"actualValue\":\"12400.00\",\"variance\":\"400.00\",\"variancePct\":\"3.33\"}");
    }

    @Test
    @DisplayName("INV-A2 마감 뒤 2027-01 실적 파일 적재는 모두 REJECTED(PERIOD_CLOSED)이고 스냅샷과 실적은 그대로다")
    void actualsOfTheClosedMonthAreRejectedByTheFileLoad() throws Exception {
        long version = data.goldenConfirmed();
        close("2027-01", version);
        List<String> variance = frozenVariance();
        LoadTestData loads = new LoadTestData(properties, jdbc, vessels, trades);
        loads.copyGoldenActuals();

        List<JobView> jobs = List.of(
                awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS")),
                awaiter.awaitTermination(LoadTestData.startLoad(mvc, "FINANCE", "ACTUALS")),
                awaiter.awaitTermination(LoadTestData.startLoad(mvc, "OPS", "ACTUALS")));

        assertThat(jobs).extracting(JobView::status).containsOnly(JobStatus.SUCCEEDED);
        assertThat(loads.batchStatuses()).containsExactly("APPLIED", "APPLIED", "APPLIED");
        assertThat(jdbc.sql("select status || ' ' || reject_reason from stg_record").query(String.class).list())
                .hasSize(20).containsOnly("REJECTED PERIOD_CLOSED");
        assertThat(jdbc.sql("select sum(rejected_count) from load_batch").query(Integer.class).single()).isEqualTo(20);
        assertThat(data.count("actual_line")).isEqualTo(20);
        assertThat(frozenVariance()).isEqualTo(variance);
    }

    /** Variance, all-trade KPIs, KR-EU KPIs and KR-NA variance for the range. */
    private List<String> queries(long version, String from, String to) throws Exception {
        List<String> bodies = new ArrayList<>();
        bodies.add(query("/api/v1/performance/variance", version, from, to, null));
        bodies.add(query("/api/v1/performance/kpis", version, from, to, null));
        bodies.add(query("/api/v1/performance/kpis", version, from, to, "KR-EU"));
        bodies.add(query("/api/v1/performance/variance", version, from, to, "KR-NA"));
        bodies.add(query("/api/v1/performance/kpis", version, from, to, "NO-SUCH"));
        bodies.add(query("/api/v1/performance/kpis", version, from, to, "KR-AS"));
        bodies.add(query("/api/v1/performance/variance", version, from, to, "KR-AS"));
        OpenApiContract.assertMatchesResponse(bodies.get(0), "getVariance", 200);
        OpenApiContract.assertMatchesResponse(bodies.get(1), "getKpis", 200);
        return bodies;
    }

    private String query(String path, long version, String from, String to, String tradeCode) throws Exception {
        var request = get(path).param("planVersionId", Long.toString(version)).param("from", from).param("to", to)
                .with(TestJwts.scopes("bpp.read"));
        if (tradeCode != null) {
            request = request.param("tradeCode", tradeCode);
        }
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private JobView close(String period, long version) throws Exception {
        UUID job = CloseTestData.startClose(mvc, period, version);
        return awaiter.awaitTermination(job);
    }

    /** {@code trade account plan actual} per {@code close_variance} row, 2 decimals, in the variance order. */
    private List<String> frozenVariance() {
        return jdbc.sql("""
                        select t.code, a.code as account, cv.plan_value, cv.actual_value
                        from close_variance cv join trade t on t.id = cv.trade_id join account a on a.id = cv.account_id
                        order by t.code, a.sort_order
                        """)
                .query((rs, rowNum) -> rs.getString("code") + " " + rs.getString("account") + " "
                        + two(rs.getBigDecimal("plan_value")) + " " + two(rs.getBigDecimal("actual_value")))
                .list();
    }

    /** {@code scope kpi plan actual} per {@code close_kpi} row at the KPI's decimals: all trades first, then by trade. */
    private List<String> frozenKpis() {
        List<String> rows = jdbc.sql("""
                        select coalesce(t.code, 'ALL') as scope, ck.kpi_code, ck.plan_value, ck.actual_value
                        from close_kpi ck left join trade t on t.id = ck.trade_id
                        order by t.code nulls first
                        """)
                .query((rs, rowNum) -> {
                    KpiCode code = KpiCode.valueOf(rs.getString("kpi_code"));
                    return rs.getString("scope") + " " + code + " " + kpi(code, rs.getBigDecimal("plan_value")) + " "
                            + kpi(code, rs.getBigDecimal("actual_value"));
                })
                .list();
        List<String> ordered = new ArrayList<>(rows);
        ordered.sort((a, b) -> {
            String[] x = a.split(" ");
            String[] y = b.split(" ");
            int scope = scopeOrder(x[0]) - scopeOrder(y[0]);
            return scope != 0 ? scope : KpiCode.valueOf(x[1]).compareTo(KpiCode.valueOf(y[1]));
        });
        return ordered;
    }

    private static int scopeOrder(String scope) {
        return switch (scope) {
            case "ALL" -> 0;
            case "KR-EU" -> 1;
            default -> 2;
        };
    }

    private static String two(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private static String kpi(KpiCode code, BigDecimal value) {
        return value == null ? "null" : value.setScale(code.precision().scale(), RoundingMode.UNNECESSARY).toPlainString();
    }

    private double closeTimer(String status) {
        Timer timer = meters.find("bpp.close.duration").tag("status", status).timer();
        return timer == null ? 0 : timer.count();
    }
}
