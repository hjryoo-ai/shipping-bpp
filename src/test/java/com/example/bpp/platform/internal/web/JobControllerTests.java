package com.example.bpp.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.ClosePreconditionsFailedException;
import com.example.bpp.shared.Violation;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** {@code GET /api/v1/jobs/{jobId}} (operationId {@code getJob}, scope {@code bpp.read}). */
@IntegrationTest
class JobControllerTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JobService jobs;

    @Autowired
    JobAwaiter awaiter;

    @Test
    void rejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/jobs/{jobId}", UUID.randomUUID()))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    @Test
    void rejectsAnInvalidToken() throws Exception {
        mvc.perform(get("/api/v1/jobs/{jobId}", UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void rejectsATokenWithoutTheReadScope() throws Exception {
        mvc.perform(get("/api/v1/jobs/{jobId}", UUID.randomUUID()).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void returnsAFinishedJob() throws Exception {
        JobView job = jobs.submit(JobType.LOAD, "alice", Map.of(), context -> Map.of("loadBatchId", 3, "total", new BigDecimal("16843800")));
        awaiter.awaitTermination(job.id());

        String body = mvc.perform(get("/api/v1/jobs/{jobId}", job.id()).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(job.id().toString()))
                .andExpect(jsonPath("$.type").value("LOAD"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.createdAt").value("2027-02-03T01:00:00Z"))
                .andExpect(jsonPath("$.result.loadBatchId").value(3))
                .andExpect(jsonPath("$.result.total").value("16843800"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatches(body, "Job");
        OpenApiContract.assertMatchesResponse(body, "getJob", 200);
    }

    /** docs/01-architecture.md section 5: an unexpected exception's own text never reaches the API. */
    @Test
    void returnsAFailedJobWithAGenericMessageForAnUnexpectedException() throws Exception {
        JobView job = jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of(), context -> {
            throw new IllegalStateException("snapshot failed: update period_close set status = 'CLOSED' "
                    + "at jdbc:postgresql://db.internal:5432/bpp?user=bpp&password=s3cr3t");
        });
        awaiter.awaitTermination(job.id());

        String body = mvc.perform(get("/api/v1/jobs/{jobId}", job.id()).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.errorMessage").value("unexpected error (IllegalStateException), see the server log"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("snapshot failed", "period_close", "db.internal", "s3cr3t");
        OpenApiContract.assertMatches(body, "Job");
    }

    @Test
    void returnsTheMessageOfAnExceptionMarkedUserVisibleAndOfADomainException() throws Exception {
        JobView marked = jobs.submit(JobType.OPTIMIZE_DEPLOYMENT, "alice", Map.of(), context -> {
            throw new VisibleFailure("Optimizer call failed after 1 attempt(s): 503 Service Unavailable");
        });
        JobView domain = jobs.submit(JobType.MONTH_END_CLOSE, "alice", Map.of(), context -> {
            throw new ClosePreconditionsFailedException(List.of(Violation.at("2027-01", "load batch 7 is still running")));
        });
        awaiter.awaitTermination(marked.id());
        awaiter.awaitTermination(domain.id());

        String body = mvc.perform(get("/api/v1/jobs/{jobId}", marked.id()).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.errorMessage").value("Optimizer call failed after 1 attempt(s): 503 Service Unavailable"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(get("/api/v1/jobs/{jobId}", domain.id()).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorMessage").value("close-preconditions-failed: 2027-01: load batch 7 is still running"));

        OpenApiContract.assertMatches(body, "Job");
    }

    static final class VisibleFailure extends RuntimeException implements UserVisibleMessage {

        VisibleFailure(String message) {
            super(message);
        }
    }

    @Test
    void acceptsARealSignedToken() throws Exception {
        JobView job = jobs.submit(JobType.LOAD, "alice", Map.of(), context -> Map.of());
        awaiter.awaitTermination(job.id());

        mvc.perform(get("/api/v1/jobs/{jobId}", job.id())
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.bearer("alice", "bpp.read")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/jobs/{jobId}", job.id())
                        .header(HttpHeaders.AUTHORIZATION, TestJwts.bearer("alice", "bpp.close")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void returnsNotFoundForAnUnknownJob() throws Exception {
        UUID unknown = UUID.randomUUID();

        String body = mvc.perform(get("/api/v1/jobs/{jobId}", unknown).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andExpect(jsonPath("$.detail").value("Job " + unknown + " not found"))
                .andExpect(jsonPath("$.instance").value("/api/v1/jobs/" + unknown))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getJob", 404);
    }

    @Test
    void rejectsAMalformedJobId() throws Exception {
        mvc.perform(get("/api/v1/jobs/{jobId}", "42").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("jobId"));
    }

    @Test
    void answersProblemJsonEvenWhenTheClientAsksForJson() throws Exception {
        var response = mvc.perform(get("/api/v1/jobs/{jobId}", UUID.randomUUID())
                        .accept(MediaType.APPLICATION_JSON)
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andReturn().getResponse();

        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    }

    @Test
    void rejectsAnUnsupportedMethod() throws Exception {
        mvc.perform(post("/api/v1/jobs/{jobId}", UUID.randomUUID()).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(405, "method-not-allowed"));
    }
}
