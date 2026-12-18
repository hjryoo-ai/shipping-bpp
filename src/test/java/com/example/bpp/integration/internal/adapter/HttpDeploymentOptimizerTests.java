package com.example.bpp.integration.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.DeploymentSolution;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The optimizer HTTP adapter against {@link MockRestServiceServer} ({@code docs/05-integration-batch.md} section 6). */
class HttpDeploymentOptimizerTests {

    static final String BASE = "http://solver.example.test";
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String BODY_MARKER = "BODY-MARKER-db.internal-password=s3cr3t";
    static final Period APRIL = Period.of(2027, 4);

    /** The request of docs/05-integration-batch.md section 6. */
    static final String DOCUMENTED_REQUEST = """
            {
              "periods": [ { "period": "2027-04", "days": 30 } ],
              "vessels": [ { "imoNumber": "9000011", "capacityCeu": 6000 }, { "imoNumber": "9000012", "capacityCeu": 5000 } ],
              "trades": [ { "code": "T1", "roundVoyageDays": 30 }, { "code": "T2", "roundVoyageDays": 15 } ],
              "demand": [
                { "period": "2027-04", "tradeCode": "T1", "volumeCeu": "9000", "marginPerCeu": "500.00" },
                { "period": "2027-04", "tradeCode": "T2", "volumeCeu": "8000", "marginPerCeu": "300.00" }
              ]
            }
            """;

    /** The response of docs/05-integration-batch.md section 6. */
    static final String DOCUMENTED_RESPONSE = """
            {
              "assignments": [
                { "period": "2027-04", "vesselImoNumber": "9000011", "tradeCode": "T1", "voyages": "1.00" },
                { "period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T1", "voyages": "0.60" },
                { "period": "2027-04", "vesselImoNumber": "9000012", "tradeCode": "T2", "voyages": "0.80" }
              ],
              "objective": "5700000.00"
            }
            """;

    MockRestServiceServer server;
    HttpDeploymentOptimizer optimizer;

    @BeforeEach
    void optimizer() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        optimizer = new HttpDeploymentOptimizer(HttpDeploymentOptimizer.api(builder.build()), JSON);
    }

    static DeploymentProblem documentedProblem() {
        // Volumes as stored (numeric(19,4)) to show that trailing zeros are dropped.
        return new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(new DeploymentProblem.Vessel("9000011", 6000), new DeploymentProblem.Vessel("9000012", 5000)),
                List.of(new DeploymentProblem.Trade("T1", 30), new DeploymentProblem.Trade("T2", 15)),
                List.of(new DeploymentProblem.Demand(APRIL, "T1", new BigDecimal("9000.0000"), Money.usd("500")),
                        new DeploymentProblem.Demand(APRIL, "T2", new BigDecimal("8000.0000"), Money.usd("300.00"))));
    }

    @Test
    void postsTheDocumentedRequestAndReadsTheDocumentedResponse() {
        server.expect(once(), requestTo(BASE + "/deployment/solve"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Content-Type", MediaType.APPLICATION_JSON_VALUE))
                .andExpect(request -> assertThat(JSON.readTree(((MockClientHttpRequest) request).getBodyAsString()))
                        .isEqualTo(JSON.readTree(DOCUMENTED_REQUEST)))
                .andRespond(withSuccess(DOCUMENTED_RESPONSE, MediaType.APPLICATION_JSON));

        DeploymentSolution solution = optimizer.optimize(documentedProblem());

        server.verify();
        assertThat(solution.assignments()).extracting(
                        a -> a.period() + " " + a.vesselImoNumber() + " " + a.tradeCode() + " " + a.voyages().toPlainString())
                .containsExactly("2027-04 9000011 T1 1.00", "2027-04 9000012 T1 0.60", "2027-04 9000012 T2 0.80");
        assertThat(solution.objective().amount().toPlainString()).isEqualTo("5700000.00");
    }

    @Test
    void writesAFractionalVolumeWithoutTrailingZerosAndANegativeMargin() {
        DeploymentProblem problem = new DeploymentProblem(List.of(DeploymentProblem.PeriodDays.of(APRIL)), List.of(),
                List.of(new DeploymentProblem.Trade("T1", 30)),
                List.of(new DeploymentProblem.Demand(APRIL, "T1", new BigDecimal("12000.2500"), Money.usd("-12.5"))));

        assertThat(JSON.writeValueAsString(optimizer.request(problem))).isEqualTo("""
                {"periods":[{"period":"2027-04","days":30}],"vessels":[],"trades":[{"code":"T1","roundVoyageDays":30}],\
                "demand":[{"period":"2027-04","tradeCode":"T1","volumeCeu":"12000.25","marginPerCeu":"-12.50"}]}""");
    }

    @Test
    void failsAt5xxWithoutRetryingAndWithoutTheBody() {
        server.expect(once(), requestTo(BASE + "/deployment/solve"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body(BODY_MARKER).contentType(MediaType.TEXT_PLAIN));

        Throwable failure = catchThrowable(() -> optimizer.optimize(documentedProblem()));

        server.verify();
        assertThat(failure).isInstanceOf(UserVisibleMessage.class)
                .hasMessage("Optimizer call failed after 1 attempt(s): 503 Service Unavailable")
                .hasCauseInstanceOf(HttpServerErrorException.class);
        assertThat(failure.getCause()).hasMessage("503 Service Unavailable on POST /deployment/solve");
        assertNoLeak(failure);
    }

    @Test
    void failsAt4xxWithoutRetryingAndWithoutTheBody() {
        server.expect(once(), requestTo(BASE + "/deployment/solve"))
                .andRespond(withBadRequest().body(BODY_MARKER).contentType(MediaType.APPLICATION_JSON));

        Throwable failure = catchThrowable(() -> optimizer.optimize(documentedProblem()));

        server.verify();
        assertThat(failure).hasMessage("Optimizer call failed after 1 attempt(s): 400 Bad Request")
                .hasCauseInstanceOf(HttpClientErrorException.class);
        assertNoLeak(failure);
    }

    @Test
    void namesTheKindOfAnIoErrorButNotItsMessageAndDoesNotRetry() {
        server.expect(once(), requestTo(BASE + "/deployment/solve"))
                .andRespond(withException(new IOException("connection reset by " + BODY_MARKER)));

        Throwable failure = catchThrowable(() -> optimizer.optimize(documentedProblem()));

        server.verify();
        assertThat(failure).hasMessage("Optimizer call failed after 1 attempt(s): I/O error (IOException)")
                .hasCauseInstanceOf(ResourceAccessException.class);
        assertThat(failure.getMessage()).doesNotContain(BODY_MARKER, "solver.example.test");
    }

    @Test
    void rejectsAResponseNotInTheAgreedShapeWithoutRepeatingIt() {
        List<String> bodies = List.of(
                "<html>" + BODY_MARKER,
                "[\"" + BODY_MARKER + "\"]",
                "{\"objective\":\"1.00\"}",
                "{\"assignments\":[\"" + BODY_MARKER + "\"],\"objective\":\"1.00\"}",
                "{\"assignments\":[{\"period\":\"" + BODY_MARKER + "\",\"vesselImoNumber\":\"9000011\",\"tradeCode\":\"T1\",\"voyages\":\"1\"}],\"objective\":\"1\"}",
                "{\"assignments\":[{\"period\":\"2027-04\",\"tradeCode\":\"T1\",\"voyages\":\"1\"}],\"objective\":\"1\"}",
                "{\"assignments\":[{\"period\":\"2027-04\",\"vesselImoNumber\":\"9000011\",\"tradeCode\":\"T1\",\"voyages\":1.5}],\"objective\":\"1\"}",
                "{\"assignments\":[{\"period\":\"2027-04\",\"vesselImoNumber\":\"9000011\",\"tradeCode\":\"T1\",\"voyages\":\"1e3\"}],\"objective\":\"1\"}",
                "{\"assignments\":[]}");
        for (String body : bodies) {
            server.expect(once(), requestTo(BASE + "/deployment/solve")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }

        List<String> messages = bodies.stream()
                .map(_ -> catchThrowable(() -> optimizer.optimize(documentedProblem())))
                .peek(failure -> assertThat(failure).isInstanceOf(UserVisibleMessage.class))
                .map(Throwable::getMessage)
                .toList();

        server.verify();
        String head = "Optimizer response is not in the agreed shape: ";
        assertThat(messages).containsExactly(
                head + "the body is not JSON",
                head + "the body is not an object",
                head + "assignments is not an array",
                head + "assignments[0] is not an object",
                head + "assignments[0].period is not a yyyy-MM month",
                head + "assignments[0].vesselImoNumber is not a string",
                head + "assignments[0].voyages is not a string",
                head + "assignments[0].voyages is not a decimal string",
                head + "objective is not a decimal string");
        assertThat(messages).allSatisfy(message -> assertThat(message).doesNotContain(BODY_MARKER));
    }

    @Test
    void passesValuesThroughForTheDeploymentModuleToCheck() {
        // Shape only: an unknown vessel, a zero and three decimals are for the deployment module to refuse.
        server.expect(once(), requestTo(BASE + "/deployment/solve")).andRespond(withSuccess("""
                {"assignments":[{"period":"2030-01","vesselImoNumber":"x","tradeCode":"T9","voyages":"0.125"},
                                {"period":"2027-04","vesselImoNumber":"9000011","tradeCode":"T1","voyages":"0"}],
                 "objective":"-1"}""", MediaType.APPLICATION_JSON));

        DeploymentSolution solution = optimizer.optimize(documentedProblem());

        assertThat(solution.assignments()).extracting(a -> a.voyages().toPlainString()).containsExactly("0.125", "0");
        assertThat(solution.assignments().getFirst().vesselImoNumber()).isEqualTo("x");
    }

    @Test
    void connectsWithinTwoSecondsAndReadsWithinTwoMinutes() {
        assertThat(HttpDeploymentOptimizer.DEFAULT_TIMEOUTS)
                .isEqualTo(new HttpSourceFeedClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(120)));
    }

    /** A real server that answers too late: the read timeout ends the only attempt. */
    @Test
    void aReadTimeoutFailsTheCallWithoutRetrying() throws IOException {
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        slow.createContext("/deployment/solve", exchange -> {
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
        slow.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        slow.start();
        try {
            HttpDeploymentOptimizer timed = HttpDeploymentOptimizer.create(
                    URI.create("http://127.0.0.1:" + slow.getAddress().getPort()), RestClient.builder(), JSON,
                    new HttpSourceFeedClient.Timeouts(Duration.ofSeconds(2), Duration.ofMillis(200)));

            Throwable failure = catchThrowable(() -> timed.optimize(documentedProblem()));

            assertThat(failure).hasMessageStartingWith("Optimizer call failed after 1 attempt(s): I/O error (")
                    .hasCauseInstanceOf(ResourceAccessException.class);
            assertThat(failure.getMessage()).doesNotContain("127.0.0.1");
            assertThat(calls).hasValue(1);
        } finally {
            slow.stop(0);
        }
    }

    /** Neither the failure nor any cause mentions the host or the body. */
    static void assertNoLeak(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).as("message of %s", t.getClass().getSimpleName())
                    .doesNotContain(BODY_MARKER, "solver.example.test");
        }
    }
}
