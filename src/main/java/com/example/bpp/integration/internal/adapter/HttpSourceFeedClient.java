package com.example.bpp.integration.internal.adapter;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.FeedControl;
import com.example.bpp.integration.internal.domain.FeedPage;
import com.example.bpp.integration.internal.domain.LoadStatus;
import com.example.bpp.integration.internal.domain.SourceFeedClient;
import com.example.bpp.integration.internal.domain.SourceSystem;
import com.example.bpp.platform.UserVisibleMessage;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;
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

/**
 * HTTP mode ({@code docs/05-integration-batch.md} section 3). The feed is a {@code @HttpExchange}
 * interface on a {@link RestClient} with a 2 second connect and a 30 second read timeout. 5xx responses
 * and I/O errors (timeouts included) are retried at most 3 times after 1, 2 and 4 seconds with Spring
 * Framework's {@link RetryTemplate}; 4xx fails at once. One fetch is one page; a page without records
 * is "nothing to load".
 */
public final class HttpSourceFeedClient implements SourceFeedClient {

    /** Connect and read timeouts. */
    public record Timeouts(Duration connect, Duration read) {

        public static final Timeouts DEFAULT = new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(30));

        public Timeouts {
            Objects.requireNonNull(connect, "connect");
            Objects.requireNonNull(read, "read");
        }
    }

    static final int MAX_RETRIES = 3;
    static final int MAX_CURSOR_LENGTH = 200;

    private static final byte[] NO_BODY = new byte[0];

    private final SourceSystem source;
    private final FeedHttpApi api;
    private final JsonMapper json;
    private final RetryTemplate retry;

    HttpSourceFeedClient(SourceSystem source, FeedHttpApi api, JsonMapper json, BackOff backOff) {
        this.source = source;
        this.api = api;
        this.json = json;
        this.retry = new RetryTemplate(RetryPolicy.builder()
                .backOff(backOff)
                .predicate(HttpSourceFeedClient::isRetryable)
                .build());
    }

    /** The client used in http mode: {@link Timeouts#DEFAULT} and {@link #defaultBackOff()}. */
    public static HttpSourceFeedClient create(SourceSystem source, URI baseUrl, RestClient.Builder builder,
            JsonMapper json) {
        return create(source, baseUrl, builder, json, Timeouts.DEFAULT, defaultBackOff());
    }

    static HttpSourceFeedClient create(SourceSystem source, URI baseUrl, RestClient.Builder builder, JsonMapper json,
            Timeouts timeouts, BackOff backOff) {
        RestClient restClient = builder.clone()
                .baseUrl(baseUrl.toString())
                .requestFactory(requestFactory(timeouts))
                .build();
        return new HttpSourceFeedClient(source, api(restClient), json, backOff);
    }

    /**
     * The feed interface on {@code restClient}, with {@link #statusHandler} in front of the default one so
     * that no exception message carries the response body.
     */
    static FeedHttpApi api(RestClient restClient) {
        RestClient bodyless = restClient.mutate()
                .defaultStatusHandler(HttpStatusCode::isError, HttpSourceFeedClient::statusHandler)
                .build();
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(bodyless)).build()
                .createClient(FeedHttpApi.class);
    }

    /**
     * Turns a 4xx or 5xx into {@link HttpClientErrorException} or {@link HttpServerErrorException} like the
     * default handler, but with a message of the status and the request path only and without the body.
     * The default message holds the whole URL and the whole response body, which would then be logged
     * with every stack trace ({@code docs/05-integration-batch.md} section 3).
     */
    private static void statusHandler(HttpRequest request, ClientHttpResponse response) throws IOException {
        HttpStatusCode status = response.getStatusCode();
        String statusText = statusText(status);
        String message = statusText + " on GET " + request.getURI().getRawPath();
        if (status.is5xxServerError()) {
            throw HttpServerErrorException.create(message, status, statusText, response.getHeaders(), NO_BODY, null);
        }
        throw HttpClientErrorException.create(message, status, statusText, response.getHeaders(), NO_BODY, null);
    }

    /** {@code "503 Service Unavailable"} from Spring's own table, never the reason phrase the server sent. */
    static String statusText(HttpStatusCode status) {
        HttpStatus known = HttpStatus.resolve(status.value());
        return known == null ? String.valueOf(status.value()) : status.value() + " " + known.getReasonPhrase();
    }

    static JdkClientHttpRequestFactory requestFactory(Timeouts timeouts) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient(timeouts));
        factory.setReadTimeout(timeouts.read());
        return factory;
    }

    static HttpClient httpClient(Timeouts timeouts) {
        return HttpClient.newBuilder().connectTimeout(timeouts.connect()).build();
    }

    /** 1, 2 and 4 seconds, then stop: at most 3 retries. */
    public static BackOff defaultBackOff() {
        ExponentialBackOff backOff = new ExponentialBackOff(1000, 2.0);
        backOff.setMaxAttempts(MAX_RETRIES);
        return backOff;
    }

    /** 5xx and I/O errors only (a read timeout is an I/O error). */
    static boolean isRetryable(Throwable e) {
        return e instanceof HttpServerErrorException || e instanceof ResourceAccessException;
    }

    @Override
    public SourceSystem source() {
        return source;
    }

    @Override
    public Set<Feed> feeds() {
        return source.feeds().isEmpty() ? Set.of() : EnumSet.copyOf(source.feeds());
    }

    @Override
    public boolean usesCursor() {
        return true;
    }

    /**
     * @throws FeedFetchException with a message of the request path, the attempts and the status code or
     *     the kind of I/O error only; never the base URL, the cursor or the response body
     */
    @Override
    public Optional<FeedPage> fetch(Feed feed, String cursor) {
        String request = "GET /feeds/" + feed.name();
        String body;
        try {
            body = retry.execute(() -> api.fetch(feed.name(), cursor));
        } catch (RetryException e) {
            Throwable last = e.getCause() == null ? e : e.getCause();
            throw new FeedFetchException(request + " failed after " + (e.getRetryCount() + 1) + " attempt(s): "
                    + failureKind(last), last);
        }
        // For logs only (FeedPage#origin); the cursor is kept out of every exception message.
        String origin = request + (cursor == null ? "" : "?cursor=" + cursor);
        return parse(body, request, origin);
    }

    /** The status of a response, or the kind of error when there was none; never an exception message. */
    static String failureKind(Throwable failure) {
        if (failure instanceof RestClientResponseException response) {
            return statusText(response.getStatusCode());
        }
        if (failure instanceof ResourceAccessException io) {
            Throwable cause = io.getCause() == null ? io : io.getCause();
            return "I/O error (" + cause.getClass().getSimpleName() + ")";
        }
        return "error (" + failure.getClass().getSimpleName() + ")";
    }

    @Override
    public void complete(Feed feed, FeedPage page, LoadStatus status) {
        // Nothing to acknowledge: the load saves the cursor of an applied batch (INV-L6).
    }

    private Optional<FeedPage> parse(String body, String request, String origin) {
        JsonNode root;
        try {
            root = json.readTree(body == null ? "" : body);
        } catch (JacksonException e) {
            throw new FeedFetchException(request + " returned a body that is not JSON", e);
        }
        if (root == null || !root.isObject() || root.get("records") == null || !root.get("records").isArray()) {
            throw new FeedFetchException(request + " returned a body without a records array");
        }
        JsonNode cursorNode = root.get("nextCursor");
        String nextCursor = null;
        if (cursorNode != null && !cursorNode.isNull()) {
            if (!cursorNode.isString() || cursorNode.stringValue().length() > MAX_CURSOR_LENGTH) {
                throw new FeedFetchException(request + " returned a nextCursor that is not a text of at most "
                        + MAX_CURSOR_LENGTH + " characters");
            }
            nextCursor = cursorNode.stringValue();
        }
        JsonNode records = root.get("records");
        if (records.isEmpty()) {
            return Optional.empty();
        }
        List<String> raw = new ArrayList<>(records.size());
        for (JsonNode record : records) {
            raw.add(json.writeValueAsString(record));
        }
        FeedControl control = FeedControl.fromJson(root.get("control")).orElse(null);
        return Optional.of(new FeedPage(raw, control, nextCursor, origin));
    }

    /**
     * The feed could not be read: retries exhausted, a 4xx, or a body not in the agreed shape. The message
     * is built here from harmless parts only, so it may be shown as the load job's {@code errorMessage}.
     */
    static final class FeedFetchException extends RuntimeException implements UserVisibleMessage {

        FeedFetchException(String message) {
            super(message);
        }

        FeedFetchException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
