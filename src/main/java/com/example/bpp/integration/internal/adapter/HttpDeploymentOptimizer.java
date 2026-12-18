package com.example.bpp.integration.internal.adapter;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.DeploymentSolution;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@link DeploymentOptimizer} over HTTP ({@code docs/05-integration-batch.md} section 6): one
 * {@code POST /deployment/solve} on a {@code @HttpExchange} interface with a 2 second connect and a 120
 * second read timeout, never retried. Checks the shape of the answer only; the deployment module checks the
 * assignments against the problem and INV-D1 before anything is saved.
 *
 * <p>Failures are {@link OptimizerCallFailedException}s whose message holds the status code, the kind of I/O
 * error or the place in the body that is not in the agreed shape: never the base URL, the body or a value
 * from it.
 */
public final class HttpDeploymentOptimizer implements DeploymentOptimizer {

    static final HttpSourceFeedClient.Timeouts DEFAULT_TIMEOUTS =
            new HttpSourceFeedClient.Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(120));
    static final String REQUEST = "POST /deployment/solve";

    private static final Pattern DECIMAL = Pattern.compile("^-?\\d+(\\.\\d+)?$");
    private static final Pattern PERIOD = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");
    private static final byte[] NO_BODY = new byte[0];

    private final OptimizerHttpApi api;
    private final JsonMapper json;

    HttpDeploymentOptimizer(OptimizerHttpApi api, JsonMapper json) {
        this.api = api;
        this.json = json;
    }

    /** The optimizer used in http mode, with {@link #DEFAULT_TIMEOUTS}. */
    public static HttpDeploymentOptimizer create(URI baseUrl, RestClient.Builder builder, JsonMapper json) {
        return create(baseUrl, builder, json, DEFAULT_TIMEOUTS);
    }

    static HttpDeploymentOptimizer create(URI baseUrl, RestClient.Builder builder, JsonMapper json,
            HttpSourceFeedClient.Timeouts timeouts) {
        RestClient restClient = builder.clone()
                .baseUrl(baseUrl.toString())
                .requestFactory(HttpSourceFeedClient.requestFactory(timeouts))
                .build();
        return new HttpDeploymentOptimizer(api(restClient), json);
    }

    /** The interface on {@code restClient}, with a status handler that keeps the response body out of exceptions. */
    static OptimizerHttpApi api(RestClient restClient) {
        RestClient bodyless = restClient.mutate()
                .defaultStatusHandler(HttpStatusCode::isError, HttpDeploymentOptimizer::statusHandler)
                .build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(bodyless)).build()
                .createClient(OptimizerHttpApi.class);
    }

    private static void statusHandler(HttpRequest request, ClientHttpResponse response) throws IOException {
        HttpStatusCode status = response.getStatusCode();
        String statusText = HttpSourceFeedClient.statusText(status);
        String message = statusText + " on " + REQUEST;
        if (status.is5xxServerError()) {
            throw HttpServerErrorException.create(message, status, statusText, response.getHeaders(), NO_BODY, null);
        }
        throw HttpClientErrorException.create(message, status, statusText, response.getHeaders(), NO_BODY, null);
    }

    @Override
    public DeploymentSolution optimize(DeploymentProblem problem) {
        String body;
        try {
            body = api.solve(json.writeValueAsString(request(problem)));
        } catch (RestClientResponseException | ResourceAccessException e) {
            throw new OptimizerCallFailedException(
                    "Optimizer call failed after 1 attempt(s): " + HttpSourceFeedClient.failureKind(e), e);
        }
        return parse(body);
    }

    /** The request body of {@code docs/05-integration-batch.md} section 6, in the problem's order. */
    ObjectNode request(DeploymentProblem problem) {
        ObjectNode root = json.createObjectNode();
        ArrayNode periods = root.putArray("periods");
        for (DeploymentProblem.PeriodDays period : problem.periods()) {
            periods.addObject().put("period", period.period().toString()).put("days", period.days());
        }
        ArrayNode vessels = root.putArray("vessels");
        for (DeploymentProblem.Vessel vessel : problem.vessels()) {
            vessels.addObject().put("imoNumber", vessel.imoNumber()).put("capacityCeu", vessel.capacityCeu());
        }
        ArrayNode trades = root.putArray("trades");
        for (DeploymentProblem.Trade trade : problem.trades()) {
            trades.addObject().put("code", trade.code()).put("roundVoyageDays", trade.roundVoyageDays());
        }
        ArrayNode demand = root.putArray("demand");
        for (DeploymentProblem.Demand line : problem.demand()) {
            demand.addObject()
                    .put("period", line.period().toString())
                    .put("tradeCode", line.tradeCode())
                    .put("volumeCeu", plain(line.volumeCeu()))
                    .put("marginPerCeu", line.marginPerCeu().amount().toPlainString());
        }
        return root;
    }

    /** {@code 9000.0000} as {@code "9000"}, {@code 12000.2500} as {@code "12000.25"}. */
    private static String plain(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private DeploymentSolution parse(String body) {
        JsonNode root;
        try {
            root = json.readTree(body == null ? "" : body);
        } catch (JacksonException e) {
            throw shape("the body is not JSON", e);
        }
        if (root == null || !root.isObject()) {
            throw shape("the body is not an object", null);
        }
        JsonNode items = root.get("assignments");
        if (items == null || !items.isArray()) {
            throw shape("assignments is not an array", null);
        }
        List<DeploymentSolution.Assignment> assignments = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            JsonNode item = items.get(i);
            String at = "assignments[" + i + "]";
            if (!item.isObject()) {
                throw shape(at + " is not an object", null);
            }
            String period = text(item, "period", at);
            if (!PERIOD.matcher(period).matches()) {
                throw shape(at + ".period is not a yyyy-MM month", null);
            }
            String vessel = text(item, "vesselImoNumber", at);
            String trade = text(item, "tradeCode", at);
            String voyages = text(item, "voyages", at);
            if (!DECIMAL.matcher(voyages).matches()) {
                throw shape(at + ".voyages is not a decimal string", null);
            }
            assignments.add(new DeploymentSolution.Assignment(Period.parse(period), vessel, trade, new BigDecimal(voyages)));
        }
        JsonNode objective = root.get("objective");
        if (objective == null || !objective.isString() || !DECIMAL.matcher(objective.stringValue()).matches()) {
            throw shape("objective is not a decimal string", null);
        }
        return new DeploymentSolution(assignments, Money.usd(new BigDecimal(objective.stringValue())));
    }

    private static String text(JsonNode item, String field, String at) {
        JsonNode node = item.get(field);
        if (node == null || !node.isString()) {
            throw shape(at + "." + field + " is not a string", null);
        }
        return node.stringValue();
    }

    private static OptimizerCallFailedException shape(String what, Throwable cause) {
        return new OptimizerCallFailedException("Optimizer response is not in the agreed shape: " + what, cause);
    }

    /**
     * The optimizer could not be called or answered outside the agreed shape. The message is built here from
     * harmless parts only and becomes the job's {@code errorMessage}.
     */
    static final class OptimizerCallFailedException extends RuntimeException implements UserVisibleMessage {

        OptimizerCallFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
