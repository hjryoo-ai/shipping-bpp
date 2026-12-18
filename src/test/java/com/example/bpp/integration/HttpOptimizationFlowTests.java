package com.example.bpp.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.deployment.DeploymentTestData;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.support.DefaultProfileTest;
import com.example.bpp.support.FakeExternalSystems;
import com.example.bpp.support.FakeExternalSystems.Reply;
import com.example.bpp.support.FakeExternalSystems.Request;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.TestJwts;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The optimizer in HTTP mode, switched on by configuration only ({@link DefaultProfileTest}), from
 * {@code POST /plan-versions/{id}/deployment/optimize} to the saved deployment plan: the request body of
 * {@code docs/05-integration-batch.md} section 6 as a local server receives it, the answer saved with
 * {@code CAP_CEU} (INV-D3), an answer that breaks INV-D1 refused, and failed calls reported without the
 * address or the body. The data is the deployment example of {@code docs/06-testing.md} section 3.
 */
@DefaultProfileTest
class HttpOptimizationFlowTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** {@code docs/05-integration-batch.md} section 6, byte for byte in meaning and JSON types. */
    private static final String EXPECTED_REQUEST = """
            {
              "periods": [ { "period": "2027-04", "days": 30 } ],
              "vessels": [ { "imoNumber": "9000011", "capacityCeu": 6000 }, { "imoNumber": "9000012", "capacityCeu": 5000 } ],
              "trades": [ { "code": "T1", "roundVoyageDays": 30 }, { "code": "T2", "roundVoyageDays": 15 } ],
              "demand": [
                { "period": "2027-04", "tradeCode": "T1", "volumeCeu": "9000", "marginPerCeu": "500.00" },
                { "period": "2027-04", "tradeCode": "T2", "volumeCeu": "8000", "marginPerCeu": "300.00" }
              ]
            }""";

    private static final String EXAMPLE_ANSWER = """
            {
              "assignments": [
                { "period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T1", "voyages": "1.00" },
                { "period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T1", "voyages": "0.60" },
                { "period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T2", "voyages": "0.80" }
              ],
              "objective": "5700000.00"
            }""";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    PlanVersions planVersions;

    @Autowired
    ApplicationContext context;

    DeploymentTestData data;
    long version;

    @BeforeEach
    void setUp() {
        data = new DeploymentTestData(vessels, trades, fxRateSets, planVersions, jdbc);
        data.fleet();
        version = data.draft("FY2027-BUDGET-V1", data.rates());
        data.exampleDemand(version);
    }

    @Test
    void theContextHasOnlyTheHttpOptimizer() {
        assertThat(context.getBeansOfType(DeploymentOptimizer.class).values())
                .singleElement()
                .extracting(optimizer -> optimizer.getClass().getSimpleName())
                .isEqualTo("HttpDeploymentOptimizer");
    }

    @Test
    @DisplayName("INV-D3 HTTP 최적화 엔진이 받은 요청은 계약 형식이고, 응답의 배정과 CAP_CEU가 저장된다")
    void sendsTheAgreedRequestAndSavesTheAnswerWithCapacity() throws Exception {
        FakeExternalSystems.onOptimizer(_ -> Reply.json(EXAMPLE_ANSWER));

        JsonNode job = finishedJob(startOptimization());

        assertThat(job.get("status").stringValue()).as(job.toString()).isEqualTo("SUCCEEDED");
        assertThat(job.get("result")).isEqualTo(JSON.readTree("{\"planVersionId\": " + version
                + ", \"periods\": [\"2027-04\"], \"assignments\": 3, \"objective\": \"5700000.00\"}"));
        List<Request> requests = FakeExternalSystems.requests(FakeExternalSystems.OPTIMIZER);
        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.path()).isEqualTo("/optimizer/deployment/solve");
            assertThat(MediaType.parseMediaType(request.contentType()).isCompatibleWith(MediaType.APPLICATION_JSON))
                    .isTrue();
            assertThat(JSON.readTree(request.body())).isEqualTo(JSON.readTree(EXPECTED_REQUEST));
        });
        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.0000 OPTIMIZER",
                "2027-04 9000012 T1 0.60 3000.0000 OPTIMIZER",
                "2027-04 9000012 T2 0.80 4000.0000 OPTIMIZER");
        assertThat(data.storedCapacity(version)).containsExactly("2027-04 T1 9000.0000", "2027-04 T2 4000.0000");
    }

    @Test
    @DisplayName("INV-D1 HTTP 최적화 엔진의 응답이 일수를 넘으면 저장하지 않고 작업이 FAILED다")
    void refusesAnAnswerThatBreaksTheDaysRule() throws Exception {
        FakeExternalSystems.onOptimizer(_ -> Reply.json("""
                {"assignments": [
                   {"period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T1", "voyages": "1.00"},
                   {"period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T2", "voyages": "0.10"}],
                 "objective": "4800000.00"}"""));

        JsonNode job = finishedJob(startOptimization());

        assertThat(job.get("status").stringValue()).isEqualTo("FAILED");
        assertThat(job.get("errorMessage").stringValue()).isEqualTo("Optimizer result rejected: "
                + "assignments[0].voyages: INV-D1: vessel 9000011 would sail 31.50 days in 2027-04, which has 30 days; "
                + "assignments[1].voyages: INV-D1: vessel 9000011 would sail 31.50 days in 2027-04, which has 30 days");
        assertThat(data.storedDeployment(version)).isEmpty();
        assertThat(data.storedCapacity(version)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"400, 400 Bad Request", "503, 503 Service Unavailable"})
    void aFailedCallFailsTheJobOnceWithoutTheAddressOrTheBody(int status, String statusText) throws Exception {
        FakeExternalSystems.onOptimizer(_ -> new Reply(status, "{\"error\": \"SECRET-BODY-TEXT of the engine\"}"));

        JsonNode job = finishedJob(startOptimization());

        assertThat(job.get("status").stringValue()).isEqualTo("FAILED");
        assertThat(job.get("errorMessage").stringValue())
                .isEqualTo("Optimizer call failed after 1 attempt(s): " + statusText)
                .doesNotContain("127.0.0.1", String.valueOf(FakeExternalSystems.port()), "/optimizer", "SECRET");
        assertThat(FakeExternalSystems.requests(FakeExternalSystems.OPTIMIZER)).as("never retried").hasSize(1);
        assertThat(data.storedDeployment(version)).isEmpty();
        assertThat(data.storedCapacity(version)).isEmpty();
    }

    private UUID startOptimization() throws Exception {
        String body = mvc.perform(post("/api/v1/plan-versions/{id}/deployment/optimize", version)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"periods\": [\"2027-04\"]}")
                        .with(TestJwts.user("planner-9", "bpp.plan.write")))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JSON.readTree(body).get("id").stringValue());
    }

    private JsonNode finishedJob(UUID jobId) throws Exception {
        awaiter.awaitTermination(jobId);
        String body = mvc.perform(get("/api/v1/jobs/{id}", jobId).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }
}
