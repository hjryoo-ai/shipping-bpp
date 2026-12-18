package com.example.bpp.performance.internal.web;

import static com.example.bpp.performance.CloseTestData.closeRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.performance.CloseTestData;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code getClosing} and {@code closePeriod}: security, contract, the request checks and every close
 * precondition (INV-C1 to INV-C5). The close itself and the snapshot are in {@code MonthEndCloseScenarioTests}.
 */
@IntegrationTest
class ClosingControllerTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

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

    CloseTestData data;

    @BeforeEach
    void setUp() {
        data = new CloseTestData(jdbc, dataSource, planVersions);
    }

    // getClosing

    @Test
    void getClosingRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/closings/2027-01")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getClosingRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/closings/2027-01").with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getClosing", 403);
    }

    @Test
    void aMonthWithoutRowIsOpen() throws Exception {
        String body = CloseTestData.closing(mvc, "2027-01");

        assertThat(body).isEqualTo("""
                {"period":"2027-01","status":"OPEN","planVersionId":null,"closedBy":null,"closedAt":null}""");
        OpenApiContract.assertMatchesResponse(body, "getClosing", 200);
    }

    @Test
    void showsAClosingAndAClosedMonth() throws Exception {
        long version = data.goldenConfirmed();
        data.closeRow("2026-12", "CLOSED", version, null);
        data.closeRow("2027-01", "CLOSING", version, null);

        String closed = CloseTestData.closing(mvc, "2026-12");
        String closing = CloseTestData.closing(mvc, "2027-01");

        assertThat(closed).isEqualTo("{\"period\":\"2026-12\",\"status\":\"CLOSED\",\"planVersionId\":" + version
                + ",\"closedBy\":\"closer\",\"closedAt\":\"2027-01-02T00:00:00Z\"}");
        assertThat(closing).isEqualTo("{\"period\":\"2027-01\",\"status\":\"CLOSING\",\"planVersionId\":" + version
                + ",\"closedBy\":null,\"closedAt\":null}");
        OpenApiContract.assertMatchesResponse(closed, "getClosing", 200);
        OpenApiContract.assertMatchesResponse(closing, "getClosing", 200);
    }

    @Test
    void getClosingRejectsAPeriodThatIsNotAMonth() throws Exception {
        String body = mvc.perform(get("/api/v1/closings/2027-13").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactly("period");
        OpenApiContract.assertMatchesResponse(body, "getClosing", 400);
    }

    // closePeriod

    @Test
    void closePeriodRejectsARequestWithoutToken() throws Exception {
        mvc.perform(closeRequest("2027-01", 1)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void closePeriodRejectsATokenWithoutTheCloseScope() throws Exception {
        long version = data.goldenConfirmed();

        String body = mvc.perform(closeRequest("2027-01", version).with(TestJwts.scopes("bpp.read", "bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "closePeriod", 403);
        assertThat(data.count("period_close")).isZero();
    }

    @Test
    void acceptsACloseWithLocationAndTheQueuedJob() throws Exception {
        long version = data.goldenConfirmed();

        var result = mvc.perform(closeRequest("2027-01", version).with(TestJwts.user("closer-1", "bpp.close")))
                .andExpect(status().isAccepted())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        JsonNode job = JSON.readTree(body);
        UUID id = UUID.fromString(job.get("id").stringValue());
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/v1/jobs/" + id);
        assertThat(job.get("type").stringValue()).isEqualTo("MONTH_END_CLOSE");
        assertThat(job.get("status").stringValue()).isEqualTo("QUEUED");
        assertThat(job.get("createdAt").stringValue()).isEqualTo("2027-02-03T01:00:00Z");
        OpenApiContract.assertMatchesResponse(body, "closePeriod", 202);

        assertThat(awaiter.awaitTermination(id).status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(jdbc.sql("select closed_by from period_close").query(String.class).single()).isEqualTo("closer-1");
        assertThat(jdbc.sql("select params::text from job where id = :id").param("id", id).query(String.class).single())
                .isEqualTo("{\"period\": \"2027-01\", \"planVersionId\": " + version + "}");
    }

    @Test
    void closePeriodRejectsABodyWithoutPlanVersion() throws Exception {
        String body = mvc.perform(post("2027-01", "{}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactly("planVersionId");
        OpenApiContract.assertMatchesResponse(body, "closePeriod", 400);
    }

    @Test
    void closePeriodRejectsAPeriodThatIsNotAMonth() throws Exception {
        String body = mvc.perform(post("2027-1", "{\"planVersionId\": 1}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactly("period");
    }

    @Test
    void anUnknownPlanVersionIsAValidationErrorAtPlanVersionId() throws Exception {
        data.goldenConfirmed();

        String body = mvc.perform(closeRequest("2027-01", 999).with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("planVersionId: Unknown plan version 999");
        assertThat(data.count("period_close")).isZero();
        assertThat(data.count("job")).isZero();
    }

    @Test
    @DisplayName("INV-C1 마감된 월은 다시 마감할 수 없다")
    void aClosedMonthCannotBeClosedAgain() throws Exception {
        long version = data.goldenConfirmed();
        data.closeRow("2027-01", "CLOSED", version, null);

        String body = mvc.perform(closeRequest("2027-01", version).with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(409, "period-closed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(body).get("detail").stringValue()).isEqualTo("Period 2027-01 is already closed");
        OpenApiContract.assertMatchesResponse(body, "closePeriod", 409);
        assertThat(data.count("job")).isZero();
    }

    @Test
    @DisplayName("INV-C1 마감 중인 월에 다시 온 마감 요청도 409 period-closed다")
    void aClosingMonthCannotBeClosedAgain() throws Exception {
        long version = data.goldenConfirmed();
        data.closeRow("2027-01", "CLOSING", version, null);

        mvc.perform(closeRequest("2027-01", version).with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(409, "period-closed"));

        assertThat(data.count("job")).isZero();
    }

    @Test
    @DisplayName("INV-C1 마감된 월이면 다른 검사보다 먼저 409다")
    void periodClosedComesBeforeTheOtherChecks() throws Exception {
        long version = data.goldenConfirmed();
        data.closeRow("2027-01", "CLOSED", version, null);

        mvc.perform(closeRequest("2027-01", 999).with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(409, "period-closed"));
    }

    @Test
    @DisplayName("INV-C2 확정되지 않은 버전과는 마감할 수 없다")
    void aDraftVersionCannotBeTheBaseline() throws Exception {
        long version = data.goldenDraft();

        String body = rejected("2027-01", version);

        assertThat(errors(body)).containsExactly(
                "planVersionId: Plan version FY2027-BUDGET-V1 is DRAFT; a close compares with a CONFIRMED version");
        OpenApiContract.assertMatchesResponse(body, "closePeriod", 422);
    }

    @Test
    @DisplayName("INV-C2 회계연도가 마감 월의 연도와 다른 버전과는 마감할 수 없다")
    void theVersionMustBeOfTheYearOfTheMonth() throws Exception {
        long version = data.goldenConfirmed();

        String body = rejected("2026-12", version);

        assertThat(errors(body)).containsExactly(
                "planVersionId: Plan version FY2027-BUDGET-V1 is for fiscal year 2027, not 2026");
    }

    @Test
    @DisplayName("INV-C2 확정되지 않았고 회계연도도 다르면 둘 다 담는다")
    void reportsBothVersionProblems() throws Exception {
        long version = data.goldenDraft();

        assertThat(errors(rejected("2026-12", version))).containsExactly(
                "planVersionId: Plan version FY2027-BUDGET-V1 is DRAFT; a close compares with a CONFIRMED version",
                "planVersionId: Plan version FY2027-BUDGET-V1 is for fiscal year 2027, not 2026");
    }

    @Test
    @DisplayName("INV-C3 마감 이력이 있으면 직전 월이 마감되어 있어야 한다")
    void thePreviousMonthMustBeClosed() throws Exception {
        long version = data.goldenConfirmed();
        data.closeRow("2026-11", "CLOSED", version, null);

        assertThat(errors(rejected("2027-01", version)))
                .containsExactly("period: The previous month 2026-12 is OPEN, not CLOSED");
    }

    @Test
    @DisplayName("INV-C3 직전 월이 마감 중이면 마감된 것이 아니다")
    void aClosingPreviousMonthIsNotClosed() throws Exception {
        long version = data.goldenConfirmed();
        data.closeRow("2026-12", "CLOSING", version, null);

        assertThat(errors(rejected("2027-01", version)))
                .containsExactly("period: The previous month 2026-12 is CLOSING, not CLOSED");
    }

    @Test
    @DisplayName("INV-C3 직전 월은 연도를 넘어도 달력의 직전 월이다")
    void thePreviousMonthOfJanuaryIsDecemberOfTheYearBefore() throws Exception {
        long version = data.goldenConfirmed();
        data.closeRow("2026-12", "CLOSED", version, null);

        UUID job = CloseTestData.startClose(mvc, "2027-01", version);

        assertThat(awaiter.awaitTermination(job).status()).isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("INV-C3 마감 이력이 없으면 어느 월이든 첫 마감이 될 수 있다")
    void anyMonthCanBeTheFirstClose() throws Exception {
        long version = data.goldenConfirmed();

        UUID job = CloseTestData.startClose(mvc, "2027-01", version);

        assertThat(awaiter.awaitTermination(job).status()).isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("INV-C4 진행 중(RECEIVING, STAGED)인 적재 배치가 있으면 마감할 수 없다")
    void aRunningLoadBlocksTheClose() throws Exception {
        long version = data.goldenConfirmed();
        long receiving = data.batch("OPS", "VOYAGES", "RECEIVING");
        long staged = data.batch("CARGO", "ACTUALS", "STAGED");
        data.batch("FINANCE", "ACTUALS", "APPLIED");
        data.batch("FINANCE", "ACTUALS", "FAILED");

        assertThat(errors(rejected("2027-01", version))).containsExactly(
                "load batch " + receiving + " (OPS VOYAGES) is still RECEIVING",
                "load batch " + staged + " (CARGO ACTUALS) is still STAGED");
    }

    @Test
    @DisplayName("INV-C4 대사에 실패한 뒤 같은 원천과 피드로 성공한 적재가 없으면 마감할 수 없다")
    void aReconFailedLoadWithoutALaterAppliedLoadBlocksTheClose() throws Exception {
        long version = data.goldenConfirmed();
        data.batch("CARGO", "ACTUALS", "APPLIED");
        long failed = data.batch("CARGO", "ACTUALS", "RECON_FAILED");
        data.batch("CARGO", "VOYAGES", "APPLIED");
        data.batch("FINANCE", "ACTUALS", "APPLIED");

        assertThat(errors(rejected("2027-01", version))).containsExactly("load batch " + failed
                + " (CARGO ACTUALS) failed reconciliation and no later CARGO ACTUALS load was applied");
    }

    @Test
    @DisplayName("INV-C4 대사에 실패한 뒤 같은 원천과 피드로 성공한 적재가 있으면 막지 않는다")
    void aLaterAppliedLoadOfTheSameSourceAndFeedClearsAReconFailure() throws Exception {
        long version = data.goldenConfirmed();
        data.batch("CARGO", "ACTUALS", "RECON_FAILED");
        data.batch("CARGO", "ACTUALS", "FAILED");
        data.batch("CARGO", "ACTUALS", "APPLIED");

        UUID job = CloseTestData.startClose(mvc, "2027-01", version);

        assertThat(awaiter.awaitTermination(job).status()).isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("INV-C5 차이 조회에 환율 누락이 있으면 마감할 수 없다")
    void aMissingFxRateBlocksTheClose() throws Exception {
        long version = data.goldenConfirmed();
        data.performance().actualLine("jpy-1", "2027-01", "KR-NA", "COST_PORT", "1000", "JPY", null);
        data.performance().actualLine("chf-1", "2027-01", "KR-EU", "COST_PORT", "10", "CHF", null);

        assertThat(errors(rejected("2027-01", version)))
                .containsExactly("No FX rate for CHF in 2027-01", "No FX rate for JPY in 2027-01");
    }

    @Test
    @DisplayName("INV-C2~C5 둘 이상 어기면 errors에 모두 담는다")
    void reportsEveryViolatedPrecondition() throws Exception {
        long version = data.goldenDraft();
        data.closeRow("2026-11", "CLOSED", version, null);
        long staged = data.batch("CARGO", "ACTUALS", "STAGED");
        data.performance().actualLine("jpy-1", "2027-01", "KR-NA", "COST_PORT", "1000", "JPY", null);

        String body = rejected("2027-01", version);

        assertThat(JSON.readTree(body).get("detail").stringValue()).isEqualTo("Period 2027-01 cannot be closed");
        assertThat(errors(body)).containsExactly(
                "planVersionId: Plan version FY2027-BUDGET-V1 is DRAFT; a close compares with a CONFIRMED version",
                "period: The previous month 2026-12 is OPEN, not CLOSED",
                "load batch " + staged + " (CARGO ACTUALS) is still STAGED",
                "No FX rate for JPY in 2027-01");
        OpenApiContract.assertMatchesResponse(body, "closePeriod", 422);
        assertThat(data.count("period_close")).isEqualTo(1);
        assertThat(data.count("job")).isZero();
    }

    @Test
    void theCurrentMonthAndLaterCannotBeClosed() throws Exception {
        long version = data.goldenConfirmed();

        // The test clock is 2027-02-03.
        assertThat(errors(rejected("2027-02", version)))
                .containsExactly("period: 2027-02 has not ended yet; only a month before 2027-02 can be closed");
        assertThat(errors(rejected("2027-05", version)))
                .containsExactly("period: 2027-05 has not ended yet; only a month before 2027-02 can be closed");
    }

    @Test
    void aMonthWithoutFiguresCanBeClosedAndHasAnEmptySnapshot() throws Exception {
        data.goldenConfirmed();
        // A confirmed FY2026 version; November 2026 has neither plan nor actual lines.
        long version2026 = jdbc.sql("""
                        insert into plan_version (code, type, fiscal_year, status, fx_rate_set_id, created_by,
                                                  confirmed_by, confirmed_at)
                        select 'FY2026-BUDGET-V1', 'BUDGET', 2026, 'CONFIRMED', id, 'fixture', 'fixture', now()
                        from fx_rate_set where code = 'FY2027-BUDGET'
                        returning id
                        """).query(Long.class).single();

        UUID job = CloseTestData.startClose(mvc, "2026-11", version2026);

        var finished = awaiter.awaitTermination(job);
        assertThat(finished.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(finished.result()).containsEntry("varianceRows", 0).containsEntry("kpiRows", 0);
        assertThat(data.count("close_variance")).isZero();
        assertThat(data.count("close_kpi")).isZero();
        assertThat(CloseTestData.closing(mvc, "2026-11")).contains("\"status\":\"CLOSED\"");
        assertThat(mvc.perform(get("/api/v1/performance/kpis").param("planVersionId", Long.toString(version2026))
                        .param("from", "2026-11").param("to", "2026-11").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).isEqualTo("[]");
    }

    private String rejected(String period, long version) throws Exception {
        return mvc.perform(closeRequest(period, version).with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(422, "close-preconditions-failed"))
                .andReturn().getResponse().getContentAsString();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder post(String period, String content) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/closings/{period}", period)
                .contentType(MediaType.APPLICATION_JSON)
                .content(content)
                .with(TestJwts.scopes("bpp.close"));
    }

    /** {@code pointer: message} or {@code message} per error, in order. */
    private static List<String> errors(String body) {
        List<String> errors = new ArrayList<>();
        for (JsonNode error : JSON.readTree(body).get("errors")) {
            JsonNode pointer = error.get("pointer");
            String message = error.get("message").stringValue();
            errors.add(pointer == null || pointer.isNull() ? message : pointer.stringValue() + ": " + message);
        }
        return errors;
    }

    private static List<String> pointers(String body) {
        List<String> pointers = new ArrayList<>();
        for (JsonNode error : JSON.readTree(body).get("errors")) {
            pointers.add(error.get("pointer").stringValue());
        }
        return pointers;
    }
}
