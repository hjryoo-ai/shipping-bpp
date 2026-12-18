package com.example.bpp.integration.internal.web;

import static com.example.bpp.integration.LoadTestData.actual;
import static com.example.bpp.integration.LoadTestData.control;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.integration.LoadTestData;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestClock;
import com.example.bpp.support.TestJwts;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * {@code /api/v1/integration/loads} ({@code listLoads}, {@code startLoad}) and
 * {@code /api/v1/integration/loads/{loadBatchId}} ({@code getLoad}).
 */
@IntegrationTest
class LoadControllerTests {

    static final String T1 = "2027-02-02T00:00:00Z";

    @Autowired
    MockMvc mvc;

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
    TestClock clock;

    LoadTestData data;

    @BeforeEach
    void masterData() {
        data = new LoadTestData(properties, jdbc, vessels, trades);
        data.masterData();
    }

    // startLoad

    @Test
    void startLoadRejectsARequestWithoutToken() throws Exception {
        mvc.perform(start("CARGO", "ACTUALS")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void startLoadRejectsATokenWithoutTheIntegrationScope() throws Exception {
        mvc.perform(start("CARGO", "ACTUALS").with(TestJwts.scopes("bpp.read", "bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
        assertThat(data.count("job")).isZero();
    }

    @Test
    void startLoadAcceptsTheLoadAsAJob() throws Exception {
        data.copyActualsFixture("cargo", "2027-02-02-cargo");

        String body = mvc.perform(start("CARGO", "ACTUALS").with(TestJwts.user("alice", "bpp.integration")))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/v1/jobs/")))
                .andExpect(jsonPath("$.type").value("LOAD"))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.createdAt").value("2027-02-03T01:00:00Z"))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "startLoad", 202);
        UUID jobId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(body, "$.id"));
        assertThat(mvc.perform(start("FINANCE", "ACTUALS").with(TestJwts.scopes("bpp.integration")))
                .andReturn().getResponse().getHeader("Location")).isNotNull();

        assertThat(awaiter.awaitTermination(jobId).status()).isEqualTo(JobStatus.SUCCEEDED);
        mvc.perform(get("/api/v1/jobs/{jobId}", jobId).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"type":"LOAD","status":"SUCCEEDED","result":{"loadBatchIds":[1]}}
                        """, JsonCompareMode.LENIENT));
        assertThat(jdbc.sql("select requested_by from job where id = :id").param("id", jobId).query(String.class).single())
                .isEqualTo("alice");
        awaitAllJobs();
    }

    @Test
    void startLoadRejectsACombinationTheSourceDoesNotSend() throws Exception {
        String body = mvc.perform(start("OPS", "FX_RATES").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("feed"))
                .andExpect(jsonPath("$.errors[0].message").value("OPS does not send FX_RATES"))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "startLoad", 400);

        mvc.perform(start("CRM", "ACTUALS").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].message").value("CRM does not send ACTUALS"));
        assertThat(data.count("job")).isZero();
    }

    @Test
    void startLoadRejectsADisabledSource() throws Exception {
        mvc.perform(start("MARKET", "FX_RATES").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("source"))
                .andExpect(jsonPath("$.errors[0].message").value("Source MARKET is disabled"));
    }

    @Test
    void startLoadRejectsAMissingOrUnknownValue() throws Exception {
        mvc.perform(post("/api/v1/integration/loads").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"CARGO\"}").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[*].pointer").value(contains("feed")));
        mvc.perform(start("CARGO", "INVOICES").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("feed"));
    }

    // listLoads

    @Test
    void listLoadsRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/integration/loads")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listLoadsRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/integration/loads").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "listLoads", 403);
    }

    @Test
    void listsLoadsNewestFirst() throws Exception {
        data.copyActualsFixture("cargo", "2027-02-02-cargo");
        awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));
        clock.advance(Duration.ofMinutes(5));
        data.writeFile("finance", "actuals", "f", List.of(actual("k1", T1, "VOL_CEU", "1", null)), control(1, "2"));
        awaiter.awaitTermination(LoadTestData.startLoad(mvc, "FINANCE", "ACTUALS"));

        String body = mvc.perform(get("/api/v1/integration/loads").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[
                          {"id":2,"source":"FINANCE","feed":"ACTUALS","status":"RECON_FAILED","receivedCount":1,
                           "appliedCount":0,"skippedCount":0,"rejectedCount":0,"controlCount":1,"controlTotal":"2",
                           "stagedTotal":"1","startedAt":"2027-02-03T01:05:00Z","finishedAt":"2027-02-03T01:05:00Z"},
                          {"id":1,"source":"CARGO","feed":"ACTUALS","status":"APPLIED","receivedCount":5,
                           "appliedCount":5,"skippedCount":0,"rejectedCount":0,"controlCount":5,
                           "controlTotal":"16843800","stagedTotal":"16843800","startedAt":"2027-02-03T01:00:00Z",
                           "finishedAt":"2027-02-03T01:00:00Z"}
                        ],"page":0,"size":50,"totalItems":2}
                        """, JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "listLoads", 200);

        mvc.perform(get("/api/v1/integration/loads").param("source", "CARGO").with(TestJwts.scopes("bpp.read")))
                .andExpect(jsonPath("$.items[*].id").value(contains(1)))
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get("/api/v1/integration/loads").param("status", "RECON_FAILED").param("size", "1")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(jsonPath("$.items[*].id").value(contains(2)))
                .andExpect(jsonPath("$.size").value(1));
        mvc.perform(get("/api/v1/integration/loads").param("page", "1").param("size", "1")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(jsonPath("$.items[*].id").value(contains(1)))
                .andExpect(jsonPath("$.totalItems").value(2));
    }

    @Test
    void listLoadsRejectsABadPageOrFilter() throws Exception {
        String body = mvc.perform(get("/api/v1/integration/loads").param("size", "201").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("size"))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "listLoads", 400);
        mvc.perform(get("/api/v1/integration/loads").param("status", "DONE").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("status"));
    }

    // getLoad

    @Test
    void getLoadRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/integration/loads/{id}", 1)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getLoadRejectsATokenWithoutTheReadScope() throws Exception {
        mvc.perform(get("/api/v1/integration/loads/{id}", 1).with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void getsALoadWithItsRejectedRecords() throws Exception {
        data.writeFile("cargo", "actuals", "a", List.of(
                actual("ok", T1, "VOL_CEU", "100", null),
                "not json",
                actual("bad-trade", T1, "VOL_CEU", "5", null).replace("KR-EU", "XX-YY")), control(3, "105"));
        awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        String body = mvc.perform(get("/api/v1/integration/loads/{id}", 1).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"id":1,"source":"CARGO","feed":"ACTUALS","status":"APPLIED","receivedCount":3,
                         "appliedCount":1,"skippedCount":0,"rejectedCount":2,"controlCount":3,"controlTotal":"105",
                         "stagedTotal":"105","startedAt":"2027-02-03T01:00:00Z","finishedAt":"2027-02-03T01:00:00Z",
                         "rejected":[
                           {"sourceKey":"#2","reason":"INVALID_PAYLOAD","detail":"Record 2 is not a JSON object"},
                           {"sourceKey":"bad-trade","reason":"UNKNOWN_REFERENCE"}
                         ]}
                        """, JsonCompareMode.LENIENT))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "getLoad", 200);
        OpenApiContract.assertMatches(body, "LoadBatchDetail");
    }

    @Test
    void getLoadAnswersNotFoundForAnUnknownBatch() throws Exception {
        String body = mvc.perform(get("/api/v1/integration/loads/{id}", 99).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andExpect(jsonPath("$.detail").value("Load batch 99 not found"))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "getLoad", 404);
    }

    private static MockHttpServletRequestBuilder start(String source, String feed) {
        return post("/api/v1/integration/loads")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"" + source + "\",\"feed\":\"" + feed + "\"}");
    }

    private void awaitAllJobs() {
        for (UUID id : jdbc.sql("select id from job").query(UUID.class).list()) {
            awaiter.awaitTermination(id);
        }
    }
}
