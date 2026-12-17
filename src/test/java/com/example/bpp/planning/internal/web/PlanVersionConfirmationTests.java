package com.example.bpp.planning.internal.web;

import static com.example.bpp.planning.PlanningTestData.amount;
import static com.example.bpp.planning.PlanningTestData.quantity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.planning.PlanningTestData;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** {@code POST /api/v1/plan-versions/{planVersionId}/confirm} ({@code confirmPlanVersion}). */
@IntegrationTest
class PlanVersionConfirmationTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    PlanVersions planVersions;

    PlanningTestData data;
    long rates;
    long version;

    @BeforeEach
    void createDraftVersion() {
        data = new PlanningTestData(trades, fxRateSets, planVersions, jdbc);
        data.trades();
        rates = data.budgetRates();
        version = data.draft("FY2027-BUDGET-V1", rates);
    }

    @Test
    void confirmPlanVersionRejectsARequestWithoutToken() throws Exception {
        confirmableLines();

        mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version)).andExpect(ProblemMatchers.problem(401, "unauthorized"));

        assertUnchanged();
    }

    @Test
    void confirmPlanVersionRejectsATokenWithoutTheConfirmScope() throws Exception {
        confirmableLines();

        String body = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version)
                        .with(TestJwts.scopes("bpp.read", "bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "confirmPlanVersion", 403);
        assertUnchanged();
    }

    @Test
    @DisplayName("INV-P7 확정하면 버전의 환율표가 잠기고 감사 로그가 남는다")
    void confirmsAVersionLocksItsRatesAndAuditsIt() throws Exception {
        confirmableLines();

        String body = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version).with(TestJwts.user("alice", "bpp.plan.confirm")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo("""
                {"id":%d,"code":"FY2027-BUDGET-V1","type":"BUDGET","fiscalYear":2027,"status":"CONFIRMED",\
                "baseVersionId":null,"fxRateSetId":%d,"description":null,"createdBy":"fixture",\
                "createdAt":"2027-02-03T01:00:00Z","confirmedBy":"alice","confirmedAt":"2027-02-03T01:00:00Z"}"""
                .formatted(version, rates));
        OpenApiContract.assertMatches(body, "PlanVersion");
        OpenApiContract.assertMatchesResponse(body, "confirmPlanVersion", 200);
        assertThat(data.status(version)).isEqualTo("CONFIRMED");
        assertThat(data.isLocked(rates)).isTrue();
        Map<String, Object> audit = jdbc.sql("""
                        select actor, action, entity_type, entity_id, detail::text as detail from audit_log
                        """).query().singleRow();
        assertThat(audit).containsEntry("actor", "alice")
                .containsEntry("action", "PLAN_VERSION_CONFIRMED")
                .containsEntry("entity_type", "plan_version")
                .containsEntry("entity_id", String.valueOf(version));
        assertThat(JSON.readTree((String) audit.get("detail")))
                .isEqualTo(JSON.readTree("{\"code\":\"FY2027-BUDGET-V1\",\"fxRateSetId\":%d}".formatted(rates)));
    }

    @Test
    @DisplayName("INV-P6 수치가 한 줄도 없으면 확정할 수 없다")
    void rejectsAVersionWithoutLines() throws Exception {
        String body = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version).with(TestJwts.scopes("bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(422, "plan-version-not-confirmable"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("lines: The plan version has no lines");
        OpenApiContract.assertMatchesResponse(body, "confirmPlanVersion", 422);
        assertUnchanged();
    }

    @Test
    @DisplayName("INV-P6 USD가 아닌 수치에 그 월과 통화의 환율이 없으면 확정할 수 없다")
    void rejectsAVersionWithAMissingFxRate() throws Exception {
        confirmableLines();
        data.lines(version,
                quantity("2027-02", "KR-EU", "VOL_CEU", "11000"),
                quantity("2027-02", "KR-EU", "CAP_CEU", "15000"),
                amount("2027-02", "KR-EU", "REV_FREIGHT", "9000000", "USD"),
                amount("2027-02", "KR-EU", "COST_PORT", "410000", "EUR"),
                amount("2027-01", "KR-NA", "COST_PORT", "300000", "JPY"));

        String body = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version).with(TestJwts.scopes("bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(422, "plan-version-not-confirmable"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "lines[2027-01/KR-NA/COST_PORT]: No FX rate for JPY in 2027-01",
                "lines[2027-02/KR-EU/COST_PORT]: No FX rate for EUR in 2027-02");
        assertUnchanged();
    }

    @Test
    @DisplayName("INV-P6 VOL_CEU가 있는 (월, 항로)에 CAP_CEU가 없으면 확정할 수 없다")
    void rejectsVolumeWithoutCapacity() throws Exception {
        confirmableLines();
        data.lines(version,
                quantity("2027-01", "KR-NA", "VOL_CEU", "8000"),
                quantity("2027-02", "KR-EU", "VOL_CEU", "11000"),
                quantity("2027-02", "KR-NA", "CAP_CEU", "10000"));

        String body = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version).with(TestJwts.scopes("bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(422, "plan-version-not-confirmable"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "lines[2027-01/KR-NA/VOL_CEU]: No CAP_CEU for KR-NA in 2027-01, which has VOL_CEU",
                "lines[2027-02/KR-EU/VOL_CEU]: No CAP_CEU for KR-EU in 2027-02, which has VOL_CEU");
        assertUnchanged();
    }

    @Test
    @DisplayName("INV-P6 어긴 조건이 둘 이상이면 errors에 모두 담는다")
    void reportsEveryViolatedCondition() throws Exception {
        data.lines(version,
                quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                amount("2027-01", "KR-EU", "COST_PORT", "400000", "EUR"),
                amount("2027-01", "KR-EU", "COST_CANAL", "500000", "GBP"));

        String body = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version).with(TestJwts.scopes("bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(422, "plan-version-not-confirmable"))
                .andExpect(jsonPath("$.type").value("urn:bpp:problem:plan-version-not-confirmable"))
                .andExpect(jsonPath("$.title").value("Plan version cannot be confirmed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "lines[2027-01/KR-EU/COST_CANAL]: No FX rate for GBP in 2027-01",
                "lines[2027-01/KR-EU/VOL_CEU]: No CAP_CEU for KR-EU in 2027-01, which has VOL_CEU");
        OpenApiContract.assertMatchesResponse(body, "confirmPlanVersion", 422);
        assertUnchanged();
    }

    @Test
    @DisplayName("INV-P1 확정된 버전은 다시 확정할 수 없다")
    void rejectsConfirmingAConfirmedVersionAgain() throws Exception {
        confirmableLines();
        data.confirm(version);

        String body = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version).with(TestJwts.user("bob", "bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(409, "plan-version-not-draft"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "confirmPlanVersion", 409);
        assertThat(jdbc.sql("select confirmed_by from plan_version").query(String.class).single()).isEqualTo("fixture");
        assertThat(jdbc.sql("select count(*) from audit_log").query(Long.class).single()).isOne();
    }

    @Test
    void confirmPlanVersionAnswersNotFoundForAnUnknownVersion() throws Exception {
        mvc.perform(post("/api/v1/plan-versions/{id}/confirm", 999).with(TestJwts.scopes("bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(404, "not-found"));
    }

    /** Lines that meet INV-P6: EUR and KRW have rates in 2027-01, USD needs none. */
    private void confirmableLines() {
        data.lines(version,
                quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                quantity("2027-01", "KR-EU", "CAP_CEU", "15000"),
                amount("2027-01", "KR-EU", "REV_FREIGHT", "9600000", "USD"),
                amount("2027-01", "KR-EU", "COST_PORT", "400000", "EUR"),
                amount("2027-01", "KR-EU", "COST_CARGO", "700000000", "KRW"));
    }

    /** INV-P7: a confirmation that did not happen leaves the version DRAFT, the set unlocked and no audit entry. */
    private void assertUnchanged() {
        assertThat(data.status(version)).isEqualTo("DRAFT");
        assertThat(data.isLocked(rates)).isFalse();
        assertThat(jdbc.sql("select count(*) from audit_log").query(Long.class).single()).isZero();
    }

    private static List<String> errors(String body) {
        return JSON.readTree(body).get("errors").valueStream()
                .map(error -> error.get("pointer").stringValue() + ": " + error.get("message").stringValue())
                .toList();
    }
}
