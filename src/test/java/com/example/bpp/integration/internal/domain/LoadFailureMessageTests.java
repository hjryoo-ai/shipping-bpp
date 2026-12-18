package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.integration.internal.adapter.TestHttpFeedClients;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.TestJwts;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a failed load job shows as {@code errorMessage} ({@code docs/01-architecture.md} section 5 and
 * {@code docs/05-integration-batch.md} section 4, "작업 결과"): only text this module built, never the
 * base URL, the cursor, a response body or a lower exception's message.
 */
@IntegrationTest
class LoadFailureMessageTests {

    static final String BASE = "http://cargo-feed.internal.example.test";
    static final String CURSOR = "cur-7Hq2";
    static final String BODY_MARKER = "BODY-MARKER-db.internal-password=s3cr3t";

    @Autowired
    LoadRunner runner;

    @Autowired
    JobService jobs;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    MockMvc mvc;

    @Test
    void aFailedHttpFetchShowsTheStatusAndTheAttemptsOnly() throws Exception {
        jdbc.sql("insert into feed_cursor (source_system, feed, cursor_value) values ('CARGO', 'ACTUALS', :cursor)")
                .param("cursor", CURSOR)
                .update();
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(times(4), requestTo(BASE + "/feeds/ACTUALS?cursor=" + CURSOR))
                .andRespond(withServerError().body(BODY_MARKER).contentType(MediaType.TEXT_PLAIN));

        JobView job = run(TestHttpFeedClients.withoutWaiting(SourceSystem.CARGO, builder, json));

        server.verify();
        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorMessage()).isEqualTo(
                "Fetching CARGO ACTUALS failed: GET /feeds/ACTUALS failed after 4 attempt(s): 500 Internal Server Error");
        String body = mvc.perform(get("/api/v1/jobs/{jobId}", job.id()).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorMessage").value(job.errorMessage()))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(BODY_MARKER, "cargo-feed.internal", CURSOR);
    }

    @Test
    void aFetchFailureOfAnotherKindShowsItsTypeOnly() {
        JobView job = run(new ThrowingClient(new UncheckedIOException("Cannot read /var/bpp/inbox/cargo/actuals/a.jsonl",
                new java.io.IOException("disk"))));

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorMessage()).isEqualTo(
                "Fetching CARGO ACTUALS failed: unexpected error (UncheckedIOException), see the server log");
    }

    private JobView run(SourceFeedClient client) {
        UUID id = jobs.submit(JobType.LOAD, "test-user", Map.of(),
                context -> runner.run(context, client, List.of(Feed.ACTUALS))).id();
        return awaiter.awaitTermination(id);
    }

    private record ThrowingClient(RuntimeException failure) implements SourceFeedClient {

        @Override
        public SourceSystem source() {
            return SourceSystem.CARGO;
        }

        @Override
        public Set<Feed> feeds() {
            return Set.of(Feed.ACTUALS);
        }

        @Override
        public boolean usesCursor() {
            return false;
        }

        @Override
        public Optional<FeedPage> fetch(Feed feed, String cursor) {
            throw failure;
        }

        @Override
        public void complete(Feed feed, FeedPage page, LoadStatus status) {}
    }
}
