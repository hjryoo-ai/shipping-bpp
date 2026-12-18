package com.example.bpp.deployment.internal.web;

import static com.example.bpp.deployment.DeploymentTestData.APRIL;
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
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code setVesselActive} and {@code setTradeActive} end to end: what the API changes shows in the master
 * data lists and decides what the deployment plan may newly assign. Stored assignments stay.
 */
@IntegrationTest
class ActiveFleetDeploymentTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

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

    @Test
    void aVesselDeactivatedThroughTheApiCannotBeNewlyAssignedUntilItIsActiveAgain() throws Exception {
        putDeployment(assignment("9000012", "T1", "0.60")).andExpect(status().isNoContent());
        long vesselId = vessels.findByImoNumber("9000012").orElseThrow().id();

        setActive("/api/v1/vessels/{id}/active", vesselId, false);

        JsonNode listed = list("/api/v1/vessels");
        assertThat(listed.get(0).get("imoNumber").stringValue()).isEqualTo("9000011");
        assertThat(listed.get(0).get("active").booleanValue()).isTrue();
        assertThat(listed.get(1).get("imoNumber").stringValue()).isEqualTo("9000012");
        assertThat(listed.get(1).get("active").booleanValue()).isFalse();
        // The stored assignment stays.
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000012 T1 0.60 3000.0000 MANUAL");

        String refused = putDeployment(assignment("9000012", "T2", "0.80"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(refused).get("errors").toString()).isEqualTo(
                "[{\"pointer\":\"assignments[0].vesselImoNumber\",\"message\":\"Vessel 9000012 is inactive\"}]");
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000012 T1 0.60 3000.0000 MANUAL");

        // The optimizer input leaves it out: only 9000011 is deployed.
        JobView job = optimize();
        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000011 T1 1.00 6000.0000 OPTIMIZER");

        setActive("/api/v1/vessels/{id}/active", vesselId, true);

        assertThat(list("/api/v1/vessels").get(1).get("active").booleanValue()).isTrue();
        putDeployment(assignment("9000012", "T2", "0.80")).andExpect(status().isNoContent());
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000012 T2 0.80 4000.0000 MANUAL");
    }

    @Test
    void aTradeDeactivatedThroughTheApiCannotBeNewlyAssignedUntilItIsActiveAgain() throws Exception {
        putDeployment(assignment("9000012", "T2", "0.80")).andExpect(status().isNoContent());
        long tradeId = trades.findByCode("T2").orElseThrow().id();

        setActive("/api/v1/trades/{id}/active", tradeId, false);

        JsonNode listed = list("/api/v1/trades");
        assertThat(listed.get(0).get("code").stringValue()).isEqualTo("T1");
        assertThat(listed.get(0).get("active").booleanValue()).isTrue();
        assertThat(listed.get(1).get("code").stringValue()).isEqualTo("T2");
        assertThat(listed.get(1).get("active").booleanValue()).isFalse();
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000012 T2 0.80 4000.0000 MANUAL");

        String refused = putDeployment(assignment("9000011", "T2", "1.00"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(refused).get("errors").toString()).isEqualTo(
                "[{\"pointer\":\"assignments[0].tradeCode\",\"message\":\"Trade T2 is inactive\"}]");
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000012 T2 0.80 4000.0000 MANUAL");

        // The optimizer input leaves it out: only T1 is deployed (T1 9000 CEU, then 9000012 has 15 days left).
        JobView job = optimize();
        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.0000 OPTIMIZER",
                "2027-04 9000012 T1 0.60 3000.0000 OPTIMIZER");

        setActive("/api/v1/trades/{id}/active", tradeId, true);

        assertThat(list("/api/v1/trades").get(1).get("active").booleanValue()).isTrue();
        putDeployment(assignment("9000011", "T2", "1.00")).andExpect(status().isNoContent());
        assertThat(data.storedDeployment(version)).containsExactly("2027-04 9000011 T2 1.00 6000.0000 MANUAL");
    }

    private void setActive(String path, long id, boolean active) throws Exception {
        mvc.perform(put(path, id).with(TestJwts.scopes("bpp.masterdata.write"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":" + active + "}"))
                .andExpect(status().isNoContent());
    }

    private JsonNode list(String path) throws Exception {
        return JSON.readTree(mvc.perform(get(path).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private ResultActions putDeployment(String assignment) throws Exception {
        return mvc.perform(writing(put("/api/v1/plan-versions/{id}/deployment", version),
                "{\"assignments\": [" + assignment + "]}"));
    }

    private JobView optimize() throws Exception {
        String body = mvc.perform(writing(post("/api/v1/plan-versions/{id}/deployment/optimize", version),
                        "{\"periods\": [\"" + APRIL + "\"]}"))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return awaiter.awaitTermination(UUID.fromString(JSON.readTree(body).get("id").stringValue()));
    }

    private static String assignment(String vessel, String trade, String voyages) {
        return "{\"period\": \"" + APRIL + "\", \"vesselImoNumber\": \"" + vessel + "\", \"tradeCode\": \"" + trade
                + "\", \"voyages\": \"" + voyages + "\"}";
    }

    private static MockHttpServletRequestBuilder writing(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body).with(TestJwts.scopes("bpp.plan.write"));
    }
}
