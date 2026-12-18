package com.example.bpp.deployment.internal.domain;

import static com.example.bpp.deployment.DeploymentTestData.APRIL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.deployment.DeploymentTestData;
import com.example.bpp.integration.internal.adapter.TestHttpDeploymentOptimizers;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * An optimization job with the HTTP optimizer of the integration module on a mock server: the module does
 * not trust the response ({@code docs/05-integration-batch.md} section 6). The test context runs in greedy
 * mode, so the HTTP optimizer is handed to the service's internal entry point.
 */
@IntegrationTest
class HttpOptimizationJobTests {

    static final String BASE = "http://solver.example.test";
    static final String ACTOR = "planner-1";

    @Autowired
    DeploymentService deployment;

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
    MockRestServiceServer server;
    DeploymentOptimizer optimizer;

    @BeforeEach
    void setUp() {
        data = new DeploymentTestData(vessels, trades, fxRateSets, planVersions, jdbc);
        data.fleet();
        version = data.draft("FY2027-BUDGET-V1", data.rates());
        data.exampleDemand(version);
        // A manual plan that a refused response must leave as it is.
        deployment.replace(version, List.of(
                new AssignmentInput(Period.parse(APRIL), "9000011", "T2", new BigDecimal("2.00"))), ACTOR);

        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        optimizer = TestHttpDeploymentOptimizers.on(builder, JsonMapper.builder().build());
    }

    @Test
    @DisplayName("INV-D1 HTTP 최적화 응답이 일수 규칙을 어기면 저장하지 않고 작업이 FAILED이며 배선 계획과 CAP_CEU가 그대로다")
    void refusesAResponseThatBreaksTheDaysRule() {
        List<String> before = data.storedDeployment(version);
        List<String> capacityBefore = data.storedCapacity(version);
        server.expect(once(), requestTo(BASE + "/deployment/solve")).andRespond(withSuccess("""
                {"assignments":[
                  {"period":"2027-04","vesselImoNumber":"9000011","tradeCode":"T1","voyages":"1.00"},
                  {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T1","voyages":"0.60"},
                  {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T2","voyages":"1.80"}],
                 "objective":"6900000.00"}""", MediaType.APPLICATION_JSON));

        JobView job = run();

        server.verify();
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorMessage()).isEqualTo("Optimizer result rejected: "
                + "assignments[1].voyages: INV-D1: vessel 9000012 would sail 45.00 days in 2027-04, which has 30 days; "
                + "assignments[2].voyages: INV-D1: vessel 9000012 would sail 45.00 days in 2027-04, which has 30 days");
        assertThat(job.errorMessage()).doesNotContain("solver.example.test");
        assertThat(before).containsExactly("2027-04 9000011 T2 2.00 12000.0000 MANUAL");
        assertThat(data.storedDeployment(version)).isEqualTo(before);
        assertThat(data.storedCapacity(version)).isEqualTo(capacityBefore).containsExactly("2027-04 T2 12000.0000");
    }

    @Test
    void savesAValidResponseLikeTheHeuristic() {
        server.expect(once(), requestTo(BASE + "/deployment/solve")).andRespond(withSuccess("""
                {"assignments":[
                  {"period":"2027-04","vesselImoNumber":"9000011","tradeCode":"T1","voyages":"1.00"},
                  {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T1","voyages":"0.60"},
                  {"period":"2027-04","vesselImoNumber":"9000012","tradeCode":"T2","voyages":"0.80"}],
                 "objective":"1.00"}""", MediaType.APPLICATION_JSON));

        JobView job = run();

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        // The objective is computed here, not taken from the response.
        assertThat(job.result()).containsEntry("objective", "5700000.00");
        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.0000 OPTIMIZER",
                "2027-04 9000012 T1 0.60 3000.0000 OPTIMIZER",
                "2027-04 9000012 T2 0.80 4000.0000 OPTIMIZER");
        assertThat(data.storedCapacity(version)).containsExactly("2027-04 T1 9000.0000", "2027-04 T2 4000.0000");
    }

    @Test
    void anUnavailableOptimizerFailsTheJobWithTheStatusOnly() {
        server.expect(once(), requestTo(BASE + "/deployment/solve"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("upstream db.internal down"));

        JobView job = run();

        server.verify();
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorMessage()).isEqualTo("Optimizer call failed after 1 attempt(s): 503 Service Unavailable");
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000011 T2 2.00 12000.0000 MANUAL");
    }

    private JobView run() {
        return awaiter.awaitTermination(
                deployment.startOptimization(version, List.of(Period.parse(APRIL)), ACTOR, optimizer).id());
    }
}
