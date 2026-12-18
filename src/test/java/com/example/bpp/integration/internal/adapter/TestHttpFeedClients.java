package com.example.bpp.integration.internal.adapter;

import com.example.bpp.integration.internal.domain.SourceFeedClient;
import com.example.bpp.integration.internal.domain.SourceSystem;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The HTTP adapter for tests of other packages: on a given builder (for example one bound to a mock server), without real waits. */
public final class TestHttpFeedClients {

    private TestHttpFeedClients() {}

    /** Retries like {@link HttpSourceFeedClient#defaultBackOff()} (3 times) but waits 0 ms. */
    public static SourceFeedClient withoutWaiting(SourceSystem source, RestClient.Builder builder, JsonMapper json) {
        return new HttpSourceFeedClient(source, HttpSourceFeedClient.api(builder.build()), json, () -> {
            BackOffExecution real = HttpSourceFeedClient.defaultBackOff().start();
            return () -> real.nextBackOff() == BackOffExecution.STOP ? BackOffExecution.STOP : 0;
        });
    }
}
