package com.example.bpp.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Every external system of {@link DefaultProfileTest} on one local HTTP server (the JDK's
 * {@link HttpServer}) on a free port of the loopback address:
 *
 * <ul>
 *   <li>{@code /issuer}: the token issuer of {@link TestIssuer} (OpenID discovery document and JWKS);
 *   <li>{@code /sources/<source>}: the base URL of each source in HTTP mode
 *       ({@code docs/05-integration-batch.md} section 3), answered by {@link #onSources};
 *   <li>{@code /optimizer}: the base URL of the optimization engine (section 6), answered by {@link #onOptimizer}.
 * </ul>
 *
 * <p>The server starts once per test JVM and is never stopped (its threads are virtual, so daemons). Every
 * request is recorded. {@link ResetExtension} forgets the requests and the scripted answers before each test:
 * sources then answer an empty page and the optimizer answers {@code 500}.
 */
public final class FakeExternalSystems {

    /** One request as the server received it. {@code query} is the raw query string or {@code null}. */
    public record Request(String method, String path, String query, String contentType, String body) {}

    /** One answer: a status and a JSON body. */
    public record Reply(int status, String body) {

        public static Reply json(String body) {
            return new Reply(200, body);
        }
    }

    public static final String SOURCES = "/sources/";
    public static final String OPTIMIZER = "/optimizer";
    public static final String ISSUER = "/issuer";

    private static final Reply EMPTY_PAGE = Reply.json("{\"records\": [], \"control\": null, \"nextCursor\": null}");
    private static final Reply NOT_SCRIPTED = new Reply(500, "{\"error\": \"no answer scripted for this test\"}");

    private static final List<Request> REQUESTS = new CopyOnWriteArrayList<>();
    private static volatile Function<Request, Reply> sources = _ -> EMPTY_PAGE;
    private static volatile Function<Request, Reply> optimizer = _ -> NOT_SCRIPTED;
    private static HttpServer server;

    private FakeExternalSystems() {}

    /** {@code http://127.0.0.1:<port>}; starts the server on first use. */
    public static synchronized URI baseUrl() {
        if (server == null) {
            server = start();
        }
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    public static int port() {
        return baseUrl().getPort();
    }

    /** The answer to every {@code GET /sources/<source>/feeds/<feed>} until the next test. */
    public static void onSources(Function<Request, Reply> answer) {
        sources = answer;
    }

    /** The answer to every {@code POST /optimizer/deployment/solve} until the next test. */
    public static void onOptimizer(Function<Request, Reply> answer) {
        optimizer = answer;
    }

    /** The requests of this test whose path starts with {@code pathPrefix}, in arrival order. */
    public static List<Request> requests(String pathPrefix) {
        return REQUESTS.stream().filter(request -> request.path().startsWith(pathPrefix)).toList();
    }

    static void reset() {
        REQUESTS.clear();
        sources = _ -> EMPTY_PAGE;
        optimizer = _ -> NOT_SCRIPTED;
    }

    private static HttpServer start() {
        try {
            HttpServer created = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            created.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            created.createContext("/", FakeExternalSystems::handle);
            created.start();
            return created;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot start the fake external systems", e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String body;
            try (InputStream in = exchange.getRequestBody()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                    exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders().getFirst("Content-Type"), body);
            Reply reply;
            try {
                reply = answer(request);
            } catch (RuntimeException | Error e) {
                reply = new Reply(500, "{\"error\": \"the scripted answer failed\"}");
            }
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        }
    }

    private static Reply answer(Request request) {
        String path = request.path();
        if (path.startsWith(ISSUER + "/")) {
            return TestIssuer.answer(path.substring(ISSUER.length()))
                    .map(Reply::json)
                    .orElse(new Reply(404, "{}"));
        }
        REQUESTS.add(request);
        if (path.startsWith(SOURCES) && request.method().equals("GET")) {
            return sources.apply(request);
        }
        if (path.startsWith(OPTIMIZER + "/") && request.method().equals("POST")) {
            return optimizer.apply(request);
        }
        return new Reply(404, "{}");
    }

    /** Registered by {@link DefaultProfileTest}: before each test, forget requests and scripted answers. */
    public static final class ResetExtension implements BeforeEachCallback {

        @Override
        public void beforeEach(ExtensionContext context) {
            reset();
        }
    }
}
