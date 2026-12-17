package com.example.bpp.planning.internal.web;

import static com.example.bpp.planning.PlanningTestData.amount;
import static com.example.bpp.planning.PlanningTestData.quantity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.planning.NewPlanVersion;
import com.example.bpp.planning.PlanVersionType;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.planning.PlanningTestData;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestClock;
import com.example.bpp.support.TestJwts;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code /api/v1/plan-versions} ({@code listPlanVersions}, {@code createPlanVersion}) and
 * {@code /api/v1/plan-versions/{planVersionId}} ({@code getPlanVersion}, {@code deletePlanVersion}).
 */
@IntegrationTest
class PlanVersionControllerTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestClock clock;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    PlanVersions planVersions;

    PlanningTestData data;
    long rates;

    @BeforeEach
    void createRates() {
        data = new PlanningTestData(trades, fxRateSets, planVersions, jdbc);
        data.trades();
        rates = data.budgetRates();
    }

    // listPlanVersions

    @Test
    void listPlanVersionsRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/plan-versions")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listPlanVersionsRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/plan-versions").with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listPlanVersions", 403);
    }

    @Test
    void listsVersionsNewestFirst() throws Exception {
        long budget = data.draft("FY2027-BUDGET-V1", rates);
        data.lines(budget, quantity("2027-01", "KR-EU", "CAP_CEU", "1"));
        clock.advance(Duration.ofHours(1));
        data.confirm(budget);
        clock.advance(Duration.ofHours(1));
        long forecast = data.draft("FY2027-FC-Q1", rates);

        String body = mvc.perform(get("/api/v1/plan-versions").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [
                          {"id":%d,"code":"FY2027-FC-Q1","type":"BUDGET","fiscalYear":2027,"status":"DRAFT",
                           "baseVersionId":null,"fxRateSetId":%d,"description":null,"createdBy":"fixture",
                           "createdAt":"2027-02-03T03:00:00Z","confirmedBy":null,"confirmedAt":null},
                          {"id":%d,"code":"FY2027-BUDGET-V1","type":"BUDGET","fiscalYear":2027,"status":"CONFIRMED",
                           "baseVersionId":null,"fxRateSetId":%d,"description":null,"createdBy":"fixture",
                           "createdAt":"2027-02-03T01:00:00Z","confirmedBy":"fixture","confirmedAt":"2027-02-03T02:00:00Z"}
                        ]
                        """.formatted(forecast, rates, budget, rates), JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesArrayOf(body, "PlanVersion");
        OpenApiContract.assertMatchesResponse(body, "listPlanVersions", 200);
    }

    @Test
    void filtersVersionsByFiscalYearAndStatus() throws Exception {
        long confirmed = data.draft("FY2027-BUDGET-V1", rates);
        data.lines(confirmed, quantity("2027-01", "KR-EU", "CAP_CEU", "1"));
        data.confirm(confirmed);
        data.draft("FY2027-BUDGET-V2", rates);
        create("""
                {"code":"FY2028-BUDGET-V1","type":"BUDGET","fiscalYear":2028,"fxRateSetId":%d}
                """.formatted(rates));

        assertThat(codes("fiscalYear", "2027")).containsExactly("FY2027-BUDGET-V2", "FY2027-BUDGET-V1");
        assertThat(codes("status", "CONFIRMED")).containsExactly("FY2027-BUDGET-V1");
        assertThat(codes("status", "DRAFT")).containsExactly("FY2028-BUDGET-V1", "FY2027-BUDGET-V2");
        mvc.perform(get("/api/v1/plan-versions").param("fiscalYear", "2028").param("status", "CONFIRMED")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(content().string("[]"));
    }

    @Test
    void listPlanVersionsRejectsAnUnknownStatus() throws Exception {
        String body = mvc.perform(get("/api/v1/plan-versions").param("status", "OPEN").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("status"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listPlanVersions", 400);
    }

    // createPlanVersion

    @Test
    void createPlanVersionRejectsARequestWithoutToken() throws Exception {
        mvc.perform(post("/api/v1/plan-versions").contentType(MediaType.APPLICATION_JSON).content(newVersion()))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));

        assertThat(data.count("plan_version")).isZero();
    }

    @Test
    void createPlanVersionRejectsATokenWithoutTheWriteScope() throws Exception {
        mvc.perform(post("/api/v1/plan-versions").with(TestJwts.scopes("bpp.read", "bpp.plan.confirm"))
                        .contentType(MediaType.APPLICATION_JSON).content(newVersion()))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        assertThat(data.count("plan_version")).isZero();
    }

    @Test
    void createsADraftVersion() throws Exception {
        String request = """
                {"code":"FY2027-BUDGET-V1","type":"BUDGET","fiscalYear":2027,"fxRateSetId":%d,"description":"Budget"}
                """.formatted(rates);

        String body = mvc.perform(write(post("/api/v1/plan-versions")).content(request))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        long id = JSON.readTree(body).get("id").longValue();
        assertThat(body).isEqualTo("""
                {"id":%d,"code":"FY2027-BUDGET-V1","type":"BUDGET","fiscalYear":2027,"status":"DRAFT",\
                "baseVersionId":null,"fxRateSetId":%d,"description":"Budget","createdBy":"alice",\
                "createdAt":"2027-02-03T01:00:00Z","confirmedBy":null,"confirmedAt":null}""".formatted(id, rates));
        OpenApiContract.assertMatches(request, "PlanVersionInput");
        OpenApiContract.assertMatches(body, "PlanVersion");
        OpenApiContract.assertMatchesResponse(body, "createPlanVersion", 201);
    }

    @Test
    void rejectsADuplicateVersionCodeAsValidationFailed() throws Exception {
        data.draft("FY2027-BUDGET-V1", rates);

        String body = mvc.perform(write(post("/api/v1/plan-versions")).content(newVersion()))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("code: A plan version with code FY2027-BUDGET-V1 already exists");
        OpenApiContract.assertMatchesResponse(body, "createPlanVersion", 400);
        assertThat(data.count("plan_version")).isOne();
    }

    @Test
    void rejectsAnInvalidVersionWithEveryFieldError() throws Exception {
        String body = mvc.perform(write(post("/api/v1/plan-versions")).content("""
                        {"code":"fy27","fiscalYear":1999,"fxRateSetId":%d,"description":"%s"}
                        """.formatted(rates, "d".repeat(201))))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder("code", "type", "fiscalYear", "description");
    }

    @Test
    void rejectsAnUnknownVersionType() throws Exception {
        mvc.perform(write(post("/api/v1/plan-versions")).content("""
                        {"code":"FY2027-BUDGET-V1","type":"PLAN","fiscalYear":2027,"fxRateSetId":%d}
                        """.formatted(rates)))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("type"));
    }

    @Test
    void requiresAnFxRateSetUnlessCopying() throws Exception {
        String body = mvc.perform(write(post("/api/v1/plan-versions")).content("""
                        {"code":"FY2027-BUDGET-V1","type":"BUDGET","fiscalYear":2027}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("fxRateSetId: is required unless baseVersionId is given");
    }

    @Test
    void rejectsReferencesToMissingVersionsAndRateSets() throws Exception {
        String body = mvc.perform(write(post("/api/v1/plan-versions")).content("""
                        {"code":"FY2027-BUDGET-V2","type":"BUDGET","fiscalYear":2027,"baseVersionId":998,"fxRateSetId":999}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "baseVersionId: Plan version 998 does not exist",
                "fxRateSetId: FX rate set 999 does not exist");
        assertThat(data.count("plan_version")).isZero();
    }

    @Test
    @DisplayName("INV-P8 복사하면 원본의 수치를 모두 가진 DRAFT 버전이 생기고 환율표는 원본과 같다")
    void copiesAConfirmedVersionAsADraft() throws Exception {
        long base = data.draft("FY2027-BUDGET-V1", rates);
        data.lines(base,
                quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                quantity("2027-01", "KR-EU", "CAP_CEU", "15000"),
                amount("2027-01", "KR-EU", "COST_PORT", "400000", "EUR"));
        data.confirm(base);

        String body = mvc.perform(write(post("/api/v1/plan-versions")).content("""
                        {"code":"FY2027-FC-Q1","type":"FORECAST","fiscalYear":2027,"baseVersionId":%d}
                        """.formatted(base)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.type").value("FORECAST"))
                .andExpect(jsonPath("$.baseVersionId").value(base))
                .andExpect(jsonPath("$.fxRateSetId").value(rates))
                .andExpect(jsonPath("$.confirmedAt").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "createPlanVersion", 201);
        long copy = JSON.readTree(body).get("id").longValue();
        assertThat(data.storedLines(copy)).isEqualTo(data.storedLines(base)).hasSize(3);
        assertThat(jdbc.sql("select distinct updated_by from plan_line where plan_version_id = :id")
                        .param("id", copy).query(String.class).list())
                .containsExactly("alice");
    }

    @Test
    @DisplayName("INV-P8 복사 요청에 환율표를 지정하면 그 환율표를 고정한다")
    void copiesWithAnotherFxRateSet() throws Exception {
        long base = data.draft("FY2027-BUDGET-V1", rates);
        data.lines(base, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"));
        long other = data.fxRateSet("FY2027-FC-Q1");

        mvc.perform(write(post("/api/v1/plan-versions")).content("""
                        {"code":"FY2027-FC-Q1","type":"FORECAST","fiscalYear":2027,"baseVersionId":%d,"fxRateSetId":%d}
                        """.formatted(base, other)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fxRateSetId").value(other))
                .andExpect(jsonPath("$.baseVersionId").value(base));
    }

    @Test
    @DisplayName("INV-P8 복사본의 회계연도는 원본과 같아야 한다(INV-P2)")
    void rejectsACopyIntoAnotherFiscalYear() throws Exception {
        long base = data.draft("FY2027-BUDGET-V1", rates);
        data.lines(base, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"));

        String body = mvc.perform(write(post("/api/v1/plan-versions")).content("""
                        {"code":"FY2028-BUDGET-V1","type":"BUDGET","fiscalYear":2028,"baseVersionId":%d}
                        """.formatted(base)))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("fiscalYear: must equal the fiscal year 2027 of base version FY2027-BUDGET-V1");
        assertThat(data.count("plan_version")).isOne();
        assertThat(data.count("plan_line")).isOne();
    }

    // getPlanVersion

    @Test
    void getPlanVersionRejectsARequestWithoutToken() throws Exception {
        long version = data.draft("FY2027-BUDGET-V1", rates);

        mvc.perform(get("/api/v1/plan-versions/{id}", version)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getPlanVersionRejectsATokenWithoutTheReadScope() throws Exception {
        long version = data.draft("FY2027-BUDGET-V1", rates);

        mvc.perform(get("/api/v1/plan-versions/{id}", version).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void getsAVersion() throws Exception {
        long version = data.draft("FY2027-BUDGET-V1", rates);

        String body = mvc.perform(get("/api/v1/plan-versions/{id}", version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo("""
                {"id":%d,"code":"FY2027-BUDGET-V1","type":"BUDGET","fiscalYear":2027,"status":"DRAFT",\
                "baseVersionId":null,"fxRateSetId":%d,"description":null,"createdBy":"fixture",\
                "createdAt":"2027-02-03T01:00:00Z","confirmedBy":null,"confirmedAt":null}""".formatted(version, rates));
        OpenApiContract.assertMatchesResponse(body, "getPlanVersion", 200);
    }

    @Test
    void getPlanVersionAnswersNotFoundForAnUnknownVersion() throws Exception {
        String body = mvc.perform(get("/api/v1/plan-versions/{id}", 999).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andExpect(jsonPath("$.detail").value("Plan version 999 not found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getPlanVersion", 404);
    }

    // deletePlanVersion

    @Test
    void deletePlanVersionRejectsARequestWithoutToken() throws Exception {
        long version = data.draft("FY2027-BUDGET-V1", rates);

        mvc.perform(delete("/api/v1/plan-versions/{id}", version)).andExpect(ProblemMatchers.problem(401, "unauthorized"));

        assertThat(data.count("plan_version")).isOne();
    }

    @Test
    void deletePlanVersionRejectsATokenWithoutTheWriteScope() throws Exception {
        long version = data.draft("FY2027-BUDGET-V1", rates);

        String body = mvc.perform(delete("/api/v1/plan-versions/{id}", version).with(TestJwts.scopes("bpp.read", "bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "deletePlanVersion", 403);
        assertThat(data.count("plan_version")).isOne();
    }

    @Test
    void deletesADraftVersionWithItsLinesAndAuditsIt() throws Exception {
        long version = data.draft("FY2027-BUDGET-V1", rates);
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"), quantity("2027-01", "KR-EU", "CAP_CEU", "15000"));
        long other = data.draft("FY2027-BUDGET-V2", rates);
        data.lines(other, quantity("2027-01", "KR-EU", "VOL_CEU", "1"));

        mvc.perform(delete("/api/v1/plan-versions/{id}", version).with(TestJwts.user("alice", "bpp.plan.write")))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(data.count("plan_version")).isOne();
        assertThat(data.storedLines(other)).containsExactly("2027-01 KR-EU VOL_CEU 1.0000");
        assertThat(data.count("plan_line")).isOne();
        Map<String, Object> audit = jdbc.sql("""
                        select actor, action, entity_type, entity_id, detail::text as detail from audit_log
                        """).query().singleRow();
        assertThat(audit).containsEntry("actor", "alice")
                .containsEntry("action", "PLAN_VERSION_DELETED")
                .containsEntry("entity_type", "plan_version")
                .containsEntry("entity_id", String.valueOf(version))
                .containsEntry("detail", "{\"code\": \"FY2027-BUDGET-V1\"}");
    }

    @Test
    @DisplayName("INV-P1 확정된 버전은 삭제할 수 없다")
    void rejectsDeletingAConfirmedVersion() throws Exception {
        long version = data.draft("FY2027-BUDGET-V1", rates);
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"), quantity("2027-01", "KR-EU", "CAP_CEU", "15000"));
        data.confirm(version);

        String body = mvc.perform(delete("/api/v1/plan-versions/{id}", version).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(409, "plan-version-not-draft"))
                .andExpect(jsonPath("$.detail").value(
                        "Plan version FY2027-BUDGET-V1 is CONFIRMED. Copy it to a new version to make changes."))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "deletePlanVersion", 409);
        assertThat(data.status(version)).isEqualTo("CONFIRMED");
        assertThat(data.count("plan_line")).isEqualTo(2);
        assertThat(jdbc.sql("select action from audit_log").query(String.class).list())
                .containsExactly("PLAN_VERSION_CONFIRMED");
    }

    @Test
    void rejectsDeletingTheBaseOfACopy() throws Exception {
        long base = data.draft("FY2027-BUDGET-V1", rates);
        planVersions.create(new NewPlanVersion(
                "FY2027-BUDGET-V2", PlanVersionType.BUDGET, 2027, base, null, null), "fixture");

        mvc.perform(delete("/api/v1/plan-versions/{id}", base).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("planVersionId"))
                .andExpect(jsonPath("$.errors[0].message").value(
                        "Plan version FY2027-BUDGET-V1 is the base of FY2027-BUDGET-V2 and cannot be deleted"));

        assertThat(data.count("plan_version")).isEqualTo(2);
    }

    @Test
    void deletePlanVersionAnswersNotFoundForAnUnknownVersion() throws Exception {
        mvc.perform(delete("/api/v1/plan-versions/{id}", 999).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(404, "not-found"));
    }

    private String newVersion() {
        return """
                {"code":"FY2027-BUDGET-V1","type":"BUDGET","fiscalYear":2027,"fxRateSetId":%d}
                """.formatted(rates);
    }

    private void create(String json) throws Exception {
        mvc.perform(write(post("/api/v1/plan-versions")).content(json)).andExpect(status().isCreated());
    }

    private List<String> codes(String parameter, String value) throws Exception {
        String body = mvc.perform(get("/api/v1/plan-versions").param(parameter, value).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body).valueStream().map(version -> version.get("code").stringValue()).toList();
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.with(TestJwts.user("alice", "bpp.plan.write")).contentType(MediaType.APPLICATION_JSON);
    }

    private static List<String> pointers(String body) {
        return JSON.readTree(body).get("errors").valueStream().map(error -> error.get("pointer").stringValue()).toList();
    }

    private static List<String> errors(String body) {
        return JSON.readTree(body).get("errors").valueStream()
                .map(error -> error.get("pointer").stringValue() + ": " + error.get("message").stringValue())
                .toList();
    }
}
