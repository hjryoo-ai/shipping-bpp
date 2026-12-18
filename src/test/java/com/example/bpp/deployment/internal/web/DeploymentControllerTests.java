package com.example.bpp.deployment.internal.web;

import static com.example.bpp.deployment.DeploymentTestData.APRIL;
import static com.example.bpp.deployment.DeploymentTestData.amount;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.deployment.DeploymentTestData;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobView;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code getDeployment}, {@code putDeployment} and {@code optimizeDeployment}: security, contract, errors and the job. */
@IntegrationTest
class DeploymentControllerTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String EXAMPLE = """
            {"assignments": [
              {"period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T1", "voyages": "1.00"},
              {"period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T1", "voyages": "0.6"},
              {"period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T2", "voyages": "0.80"}]}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    PlanVersions planVersions;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JobAwaiter awaiter;

    DeploymentTestData data;
    long version;

    @BeforeEach
    void setUp() {
        data = new DeploymentTestData(vessels, trades, fxRateSets, planVersions, jdbc);
        data.fleet();
        version = data.draft("FY2027-BUDGET-V1", data.rates());
        data.exampleDemand(version);
    }

    // getDeployment

    @Test
    void getDeploymentRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get(path())).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getDeploymentRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get(path()).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getDeployment", 403);
    }

    @Test
    void getsTheDeploymentOrderedByMonthVesselAndTrade() throws Exception {
        putExample();
        mvc.perform(writing(put(path()), "{\"assignments\": [{\"period\": \"2027-05\", \"vesselImoNumber\": "
                        + "\"9000011\", \"tradeCode\": \"T2\", \"voyages\": \"2\"}]}"))
                .andExpect(status().isNoContent());

        String body = mvc.perform(get(path()).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String may = mvc.perform(get(path()).param("period", "2027-05").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo("""
                [{"period":"2027-04","vesselImoNumber":"9000011","tradeCode":"T1","voyages":"1.00","capacityCeu":"6000.00","source":"MANUAL"},\
                {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T1","voyages":"0.60","capacityCeu":"3000.00","source":"MANUAL"},\
                {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T2","voyages":"0.80","capacityCeu":"4000.00","source":"MANUAL"},\
                {"period":"2027-05","vesselImoNumber":"9000011","tradeCode":"T2","voyages":"2.00","capacityCeu":"12000.00","source":"MANUAL"}]""");
        assertThat(may).isEqualTo("""
                [{"period":"2027-05","vesselImoNumber":"9000011","tradeCode":"T2","voyages":"2.00","capacityCeu":"12000.00","source":"MANUAL"}]""");
        OpenApiContract.assertMatchesArrayOf(body, "DeploymentAssignment");
        OpenApiContract.assertMatchesResponse(body, "getDeployment", 200);
    }

    @Test
    void getDeploymentOfAnUnknownVersionIsNotFound() throws Exception {
        String body = mvc.perform(get("/api/v1/plan-versions/{id}/deployment", version + 99)
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getDeployment", 404);
    }

    @Test
    void getDeploymentRejectsAPeriodThatIsNotAMonth() throws Exception {
        String body = mvc.perform(get(path()).param("period", "2027-4").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactly("period");
    }

    // putDeployment

    @Test
    void putDeploymentRejectsARequestWithoutToken() throws Exception {
        mvc.perform(put(path()).contentType(MediaType.APPLICATION_JSON).content(EXAMPLE))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void putDeploymentRejectsATokenWithoutTheWriteScope() throws Exception {
        String body = mvc.perform(put(path()).contentType(MediaType.APPLICATION_JSON).content(EXAMPLE)
                        .with(TestJwts.scopes("bpp.read", "bpp.plan.confirm")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putDeployment", 403);
        assertThat(data.storedDeployment(version)).isEmpty();
    }

    @Test
    @DisplayName("INV-D3 PUT이 배선 계획을 저장하고 CAP_CEU 계획 수치를 다시 쓴다")
    void putsTheDeploymentAndRewritesCapacity() throws Exception {
        mvc.perform(put(path()).contentType(MediaType.APPLICATION_JSON).content(EXAMPLE)
                        .with(TestJwts.user("planner-7", "bpp.plan.write")))
                .andExpect(status().isNoContent());

        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.0000 MANUAL",
                "2027-04 9000012 T1 0.60 3000.0000 MANUAL",
                "2027-04 9000012 T2 0.80 4000.0000 MANUAL");
        String lines = mvc.perform(get("/api/v1/plan-versions/{id}/lines", version)
                        .param("period", APRIL).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(lines).contains(
                "{\"period\":\"2027-04\",\"tradeCode\":\"T1\",\"accountCode\":\"CAP_CEU\",\"value\":\"9000.00\",\"currency\":null}",
                "{\"period\":\"2027-04\",\"tradeCode\":\"T2\",\"accountCode\":\"CAP_CEU\",\"value\":\"4000.00\",\"currency\":null}");
        assertThat(jdbc.sql("select distinct updated_by from deployment_assignment").query(String.class).list())
                .containsExactly("planner-7");
    }

    @Test
    @DisplayName("INV-D1 PUT에서 일수를 넘는 선박은 400이고 그 선박의 줄마다 사유가 있다")
    void putDeploymentRejectsTooManyDays() throws Exception {
        String body = mvc.perform(writing(put(path()), """
                        {"assignments": [
                          {"period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T1", "voyages": "1"},
                          {"period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T2", "voyages": "0.01"}]}"""))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactly("assignments[0].voyages", "assignments[1].voyages");
        assertThat(JSON.readTree(body).get("errors").get(0).get("message").stringValue())
                .isEqualTo("INV-D1: vessel 9000011 would sail 30.15 days in 2027-04, which has 30 days");
        OpenApiContract.assertMatchesResponse(body, "putDeployment", 400);
        assertThat(data.storedDeployment(version)).isEmpty();
    }

    @Test
    void putDeploymentChecksTheFormatOfEveryLine() throws Exception {
        String body = mvc.perform(writing(put(path()), """
                        {"assignments": [
                          {"period": "2027-04", "vesselImoNumber": "900001", "tradeCode": "T1", "voyages": "1"},
                          {"period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "", "voyages": null}]}"""))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder(
                "assignments[0].vesselImoNumber", "assignments[1].tradeCode", "assignments[1].voyages");

        String empty = mvc.perform(writing(put(path()), "{\"assignments\": []}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();
        assertThat(pointers(empty)).containsExactly("assignments");
    }

    @Test
    @DisplayName("INV-D2 확정된 버전에 PUT하면 409 plan-version-not-draft다")
    void putDeploymentRejectsAConfirmedVersion() throws Exception {
        putExample();
        planVersions.confirm(version, "confirmer");

        String body = mvc.perform(writing(put(path()), EXAMPLE))
                .andExpect(ProblemMatchers.problem(409, "plan-version-not-draft"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putDeployment", 409);
    }

    @Test
    void putDeploymentOfAnUnknownVersionIsNotFound() throws Exception {
        mvc.perform(writing(put("/api/v1/plan-versions/{id}/deployment", version + 99), EXAMPLE))
                .andExpect(ProblemMatchers.problem(404, "not-found"));
    }

    // optimizeDeployment

    @Test
    void optimizeDeploymentRejectsARequestWithoutToken() throws Exception {
        mvc.perform(post(optimizePath()).contentType(MediaType.APPLICATION_JSON).content("{\"periods\": [\"2027-04\"]}"))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void optimizeDeploymentRejectsATokenWithoutTheWriteScope() throws Exception {
        String body = mvc.perform(post(optimizePath()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periods\": [\"2027-04\"]}").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "optimizeDeployment", 403);
        assertThat(jdbc.sql("select count(*) from job").query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("INV-D3 최적화 작업이 끝나면 배선 계획과 CAP_CEU 수치가 함께 바뀌어 있다")
    void acceptsAnOptimizationAndChangesDeploymentAndCapacityWhenItFinishes() throws Exception {
        var result = mvc.perform(post(optimizePath()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periods\": [\"2027-04\"]}").with(TestJwts.user("planner-9", "bpp.plan.write")))
                .andExpect(status().isAccepted())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        JsonNode accepted = JSON.readTree(body);
        UUID id = UUID.fromString(accepted.get("id").stringValue());
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/v1/jobs/" + id);
        assertThat(accepted.get("type").stringValue()).isEqualTo("OPTIMIZE_DEPLOYMENT");
        assertThat(accepted.get("status").stringValue()).isEqualTo("QUEUED");
        assertThat(accepted.get("createdAt").stringValue()).isEqualTo("2027-02-03T01:00:00Z");
        OpenApiContract.assertMatchesResponse(body, "optimizeDeployment", 202);

        JobView job = awaiter.awaitTermination(id);
        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(jdbc.sql("select params::text from job where id = :id").param("id", id).query(String.class).single())
                .isEqualTo("{\"periods\": [\"2027-04\"], \"planVersionId\": " + version + "}");
        String finished = mvc.perform(get("/api/v1/jobs/{id}", id).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JSON.readTree(finished).get("result")).isEqualTo(JSON.readTree(
                "{\"planVersionId\": " + version + ", \"periods\": [\"2027-04\"], \"assignments\": 3, \"objective\": \"5700000.00\"}"));

        String deployment = mvc.perform(get(path()).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(deployment).isEqualTo("""
                [{"period":"2027-04","vesselImoNumber":"9000011","tradeCode":"T1","voyages":"1.00","capacityCeu":"6000.00","source":"OPTIMIZER"},\
                {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T1","voyages":"0.60","capacityCeu":"3000.00","source":"OPTIMIZER"},\
                {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T2","voyages":"0.80","capacityCeu":"4000.00","source":"OPTIMIZER"}]""");
        assertThat(data.storedCapacity(version)).containsExactly("2027-04 T1 9000.0000", "2027-04 T2 4000.0000");
        assertThat(jdbc.sql("select distinct updated_by from deployment_assignment").query(String.class).list())
                .containsExactly("planner-9");
    }

    @Test
    void optimizeDeploymentChecksThePeriods() throws Exception {
        List<String> thirteen = new ArrayList<>();
        for (int i = 1; i <= 13; i++) {
            thirteen.add("\"2027-01\"");
        }
        String tooMany = mvc.perform(writing(post(optimizePath()), "{\"periods\": [" + String.join(",", thirteen) + "]}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();
        String outside = mvc.perform(writing(post(optimizePath()), "{\"periods\": [\"2027-04\", \"2028-01\", \"2027-04\"]}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();
        String none = mvc.perform(writing(post(optimizePath()), "{}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(tooMany)).containsExactly("periods");
        assertThat(pointers(outside)).containsExactly("periods[1]", "periods[2]");
        assertThat(pointers(none)).containsExactly("periods");
        OpenApiContract.assertMatchesResponse(outside, "optimizeDeployment", 400);
        assertThat(jdbc.sql("select count(*) from job").query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("INV-D2 확정된 버전의 최적화는 409이고 작업을 만들지 않는다")
    void optimizeDeploymentRejectsAConfirmedVersion() throws Exception {
        putExample();
        planVersions.confirm(version, "confirmer");

        String body = mvc.perform(writing(post(optimizePath()), "{\"periods\": [\"2027-04\"]}"))
                .andExpect(ProblemMatchers.problem(409, "plan-version-not-draft"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "optimizeDeployment", 409);
        assertThat(jdbc.sql("select count(*) from job").query(Long.class).single()).isZero();
    }

    @Test
    void optimizeDeploymentNeedsTheFxRatesOfTheMargin() throws Exception {
        planVersions.putLines(version, List.of(amount(APRIL, "T1", "COST_CANAL", "1000", "EUR")), "fixture");

        String body = mvc.perform(writing(post(optimizePath()), "{\"periods\": [\"2027-04\"]}"))
                .andExpect(ProblemMatchers.problem(422, "fx-rate-missing"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(body).get("errors").get(0).get("message").stringValue())
                .isEqualTo("No FX rate for EUR in 2027-04");
        OpenApiContract.assertMatchesResponse(body, "optimizeDeployment", 422);
    }

    @Test
    void optimizeDeploymentOfAnUnknownVersionIsNotFound() throws Exception {
        mvc.perform(writing(post("/api/v1/plan-versions/{id}/deployment/optimize", version + 99),
                        "{\"periods\": [\"2027-04\"]}"))
                .andExpect(ProblemMatchers.problem(404, "not-found"));
    }

    private void putExample() throws Exception {
        mvc.perform(writing(put(path()), EXAMPLE)).andExpect(status().isNoContent());
    }

    private String path() {
        return "/api/v1/plan-versions/" + version + "/deployment";
    }

    private String optimizePath() {
        return path() + "/optimize";
    }

    private static MockHttpServletRequestBuilder writing(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body).with(TestJwts.scopes("bpp.plan.write"));
    }

    private static List<String> pointers(String body) {
        List<String> pointers = new ArrayList<>();
        for (JsonNode error : JSON.readTree(body).get("errors")) {
            pointers.add(error.get("pointer").stringValue());
        }
        return pointers;
    }
}
