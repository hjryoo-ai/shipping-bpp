package com.example.bpp.integration.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.FeedControl;
import com.example.bpp.integration.internal.domain.FeedPage;
import com.example.bpp.integration.internal.domain.SourceSystem;
import com.example.bpp.platform.UserVisibleMessage;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The HTTP adapter against {@link MockRestServiceServer}; waits are recorded, not slept. */
class HttpSourceFeedClientTests {

    static final String BASE = "http://cargo.example.test";
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String PAGE = """
            {"records":[{"sourceKey":"c-1","value":"5900"},{"sourceKey":"c-2","value":"1"}],
             "control":{"recordCount":2,"valueTotal":"5901"},"nextCursor":"abc"}
            """;

    static final String CURSOR = "cur-7Hq2";
    static final String BODY_MARKER = "BODY-MARKER-db.internal-password=s3cr3t";

    MockRestServiceServer server;
    RecordingBackOff backOff;
    HttpSourceFeedClient client;

    @BeforeEach
    void client() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        backOff = new RecordingBackOff(HttpSourceFeedClient.defaultBackOff());
        client = new HttpSourceFeedClient(SourceSystem.CARGO, HttpSourceFeedClient.api(builder.build()), JSON, backOff);
    }

    @Test
    void readsAPage() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS?cursor=c%2B1")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        FeedPage page = client.fetch(Feed.ACTUALS, "c+1").orElseThrow();

        server.verify();
        assertThat(page.rawRecords()).containsExactly("{\"sourceKey\":\"c-1\",\"value\":\"5900\"}",
                "{\"sourceKey\":\"c-2\",\"value\":\"1\"}");
        assertThat(page.control()).isEqualTo(new FeedControl(2, new BigDecimal("5901")));
        assertThat(page.nextCursor()).isEqualTo("abc");
        assertThat(client.usesCursor()).isTrue();
        assertThat(backOff.waits).isEmpty();
    }

    @Test
    void sendsNoCursorTheFirstTimeAndTreatsAnEmptyPageAsNothingToLoad() {
        server.expect(once(), requestTo(BASE + "/feeds/VOYAGES"))
                .andRespond(withSuccess("{\"records\":[],\"control\":{\"recordCount\":0},\"nextCursor\":\"x\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(client.fetch(Feed.VOYAGES, null)).isEmpty();
        server.verify();
    }

    @Test
    void retriesA5xxAndSucceeds() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withServerError());
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        FeedPage page = client.fetch(Feed.ACTUALS, null).orElseThrow();

        server.verify();
        assertThat(page.rawRecords()).hasSize(2);
        assertThat(backOff.waits).containsExactly(1000L, 2000L);
    }

    @Test
    void retriesAnIoErrorAndSucceeds() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withException(new IOException("reset")));
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        assertThat(client.fetch(Feed.ACTUALS, null)).isPresent();
        assertThat(backOff.waits).containsExactly(1000L);
    }

    @Test
    void givesUpAfterThreeRetriesWaitingOneTwoAndFourSeconds() {
        server.expect(times(4), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withServerError());

        assertThatThrownBy(() -> client.fetch(Feed.ACTUALS, null))
                .hasMessageStartingWith("GET /feeds/ACTUALS failed after 4 attempt(s): 500 Internal Server Error")
                .hasCauseInstanceOf(HttpServerErrorException.class);
        server.verify();
        assertThat(backOff.waits).containsExactly(1000L, 2000L, 4000L);
    }

    @Test
    void failsAt4xxWithoutRetrying() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withBadRequest());

        assertThatThrownBy(() -> client.fetch(Feed.ACTUALS, null))
                .hasMessageStartingWith("GET /feeds/ACTUALS failed after 1 attempt(s): 400")
                .hasCauseInstanceOf(HttpClientErrorException.class);
        server.verify();
        assertThat(backOff.waits).isEmpty();
    }

    /**
     * docs/05-integration-batch.md section 3: the message (shown as the job's errorMessage) has the path,
     * the attempts and the status only, and no message in the cause chain (logged with the stack trace)
     * carries the response body.
     */
    @Test
    void keepsTheBaseUrlTheCursorAndTheResponseBodyOutOfTheFailure() {
        server.expect(times(4), requestTo(BASE + "/feeds/ACTUALS?cursor=" + CURSOR))
                .andRespond(withServerError().body(BODY_MARKER).contentType(MediaType.TEXT_PLAIN));

        Throwable failure = catchThrowable(() -> client.fetch(Feed.ACTUALS, CURSOR));

        server.verify();
        assertThat(failure).isInstanceOf(UserVisibleMessage.class)
                .hasMessage("GET /feeds/ACTUALS failed after 4 attempt(s): 500 Internal Server Error")
                .hasCauseInstanceOf(HttpServerErrorException.class);
        assertNoLeak(failure);
        assertThat(failure.getCause()).hasMessage("500 Internal Server Error on GET /feeds/ACTUALS");
    }

    @Test
    void keepsTheResponseBodyOutOfA4xxFailure() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS?cursor=" + CURSOR))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).body(BODY_MARKER).contentType(MediaType.APPLICATION_JSON));

        Throwable failure = catchThrowable(() -> client.fetch(Feed.ACTUALS, CURSOR));

        assertThat(failure).hasMessage("GET /feeds/ACTUALS failed after 1 attempt(s): 403 Forbidden")
                .hasCauseInstanceOf(HttpClientErrorException.class);
        assertNoLeak(failure);
    }

    @Test
    void namesTheKindOfAnIoErrorButNotItsMessage() {
        server.expect(times(4), requestTo(BASE + "/feeds/ACTUALS?cursor=" + CURSOR))
                .andRespond(withException(new IOException("connection reset by " + BODY_MARKER)));

        Throwable failure = catchThrowable(() -> client.fetch(Feed.ACTUALS, CURSOR));

        assertThat(failure).hasMessage("GET /feeds/ACTUALS failed after 4 attempt(s): I/O error (IOException)")
                .hasCauseInstanceOf(ResourceAccessException.class)
                .message().doesNotContain(BODY_MARKER, "cargo.example.test", CURSOR);
    }

    @Test
    void keepsTheCursorOutOfAShapeFailure() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS?cursor=" + CURSOR))
                .andRespond(withSuccess("<html>" + BODY_MARKER, MediaType.TEXT_HTML));

        assertThatThrownBy(() -> client.fetch(Feed.ACTUALS, CURSOR))
                .hasMessage("GET /feeds/ACTUALS returned a body that is not JSON");
    }

    /** Neither the failure nor any cause mentions the host, the cursor or the body. */
    static void assertNoLeak(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).as("message of %s", t.getClass().getSimpleName())
                    .doesNotContain(BODY_MARKER, "cargo.example.test", CURSOR);
        }
    }

    @Test
    void rejectsABodyNotInTheAgreedShape() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withSuccess("<html>", MediaType.TEXT_HTML));
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS")).andRespond(withSuccess(
                "{\"records\":[{}],\"nextCursor\":\"" + "c".repeat(201) + "\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetch(Feed.ACTUALS, null)).hasMessageContaining("without a records array");
        assertThatThrownBy(() -> client.fetch(Feed.ACTUALS, null)).hasMessageContaining("not JSON");
        assertThatThrownBy(() -> client.fetch(Feed.ACTUALS, null)).hasMessageContaining("nextCursor");
    }

    @Test
    void aMissingControlGivesNoControlValues() {
        server.expect(once(), requestTo(BASE + "/feeds/ACTUALS"))
                .andRespond(withSuccess("{\"records\":[{\"sourceKey\":\"a\"}]}", MediaType.APPLICATION_JSON));

        FeedPage page = client.fetch(Feed.ACTUALS, null).orElseThrow();

        assertThat(page.control()).isNull();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void connectsWithinTwoSecondsAndReadsWithinThirtySeconds() {
        assertThat(HttpSourceFeedClient.Timeouts.DEFAULT)
                .isEqualTo(new HttpSourceFeedClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(30)));
        assertThat(HttpSourceFeedClient.httpClient(HttpSourceFeedClient.Timeouts.DEFAULT).connectTimeout())
                .contains(Duration.ofSeconds(2));
    }

    /** A real server that answers too late: the read timeout ends each attempt, and each is retried. */
    @Test
    void aReadTimeoutIsAnIoErrorAndIsRetried() throws IOException {
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        slow.createContext("/feeds/ACTUALS", exchange -> {
            calls.incrementAndGet();
            try {
                Thread.sleep(2000);
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException | IOException e) {
                // the client has gone
            } finally {
                exchange.close();
            }
        });
        slow.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        slow.start();
        try {
            RecordingBackOff waits = new RecordingBackOff(HttpSourceFeedClient.defaultBackOff());
            HttpSourceFeedClient timed = HttpSourceFeedClient.create(SourceSystem.CARGO,
                    URI.create("http://127.0.0.1:" + slow.getAddress().getPort()), RestClient.builder(), JSON,
                    new HttpSourceFeedClient.Timeouts(Duration.ofSeconds(2), Duration.ofMillis(200)), waits);

            assertThatThrownBy(() -> timed.fetch(Feed.ACTUALS, null))
                    .hasMessageStartingWith("GET /feeds/ACTUALS failed after 4 attempt(s)")
                    .hasCauseInstanceOf(ResourceAccessException.class);
            assertThat(calls).hasValue(4);
            assertThat(waits.waits).containsExactly(1000L, 2000L, 4000L);
        } finally {
            slow.stop(0);
        }
    }

    /** Records what the real back-off would wait and waits 0 ms instead. */
    static final class RecordingBackOff implements BackOff {

        final List<Long> waits = new CopyOnWriteArrayList<>();
        private final BackOff real;

        RecordingBackOff(BackOff real) {
            this.real = real;
        }

        @Override
        public BackOffExecution start() {
            BackOffExecution execution = real.start();
            return () -> {
                long wait = execution.nextBackOff();
                if (wait == BackOffExecution.STOP) {
                    return BackOffExecution.STOP;
                }
                waits.add(wait);
                return 0;
            };
        }
    }
}
