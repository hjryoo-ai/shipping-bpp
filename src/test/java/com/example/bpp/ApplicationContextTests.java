package com.example.bpp;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.support.TestSupportConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Starts the whole application on a real embedded server. Requests must go through the server:
 * MockMvc runs the controller on the test thread and cannot show which thread serves a request.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({
    TestcontainersConfiguration.class,
    TestSupportConfiguration.class,
    ApplicationContextTests.ThreadProbeConfiguration.class
})
class ApplicationContextTests {

    static final String PROBE_PATH = "/test/request-thread";

    @Value("${local.server.port}")
    int port;

    @Autowired
    ApplicationContext context;

    @Test
    void startsTheApplicationContext() {
        assertThat(context.getBean(BppApplication.class)).isNotNull();
    }

    @Test
    void handlesRequestsOnVirtualThreads() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PROBE_PATH))
                .GET()
                .build();

        HttpResponse<String> response;
        try (HttpClient client = HttpClient.newHttpClient()) {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        }

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("virtual=true");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ThreadProbeConfiguration {

        @Bean
        ThreadProbeController threadProbeController() {
            return new ThreadProbeController();
        }

        /**
         * Lets the probe through without credentials. The application's own security stays in
         * place for every other path.
         */
        @Bean
        WebSecurityCustomizer threadProbeSecurityCustomizer() {
            return web -> web.ignoring().requestMatchers(PROBE_PATH);
        }
    }

    @RestController
    static class ThreadProbeController {

        @GetMapping(path = PROBE_PATH, produces = MediaType.TEXT_PLAIN_VALUE)
        String requestThread() {
            return "virtual=" + Thread.currentThread().isVirtual();
        }
    }
}
