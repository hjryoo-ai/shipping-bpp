package com.example.bpp.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.BppApplication;
import com.example.bpp.support.DefaultProfileTest;
import com.example.bpp.support.FakeExternalSystems;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestIssuer;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.core.env.Environment;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The default (production) profile of {@code docs/01-architecture.md} section 7: tokens are verified with
 * the keys the issuer publishes ({@code issuer-uri}), and without an issuer the application does not start.
 * Real RSA-signed tokens of {@link TestIssuer} go through the whole filter chain; nothing is mocked.
 */
@DefaultProfileTest
class IssuerJwtTests {

    private static final String READ_PATH = "/api/v1/plan-versions";

    @Autowired
    MockMvc mvc;

    @Autowired
    Environment environment;

    @Autowired
    DataSource dataSource;

    @Test
    void runsWithoutTheTestProfileAndWithTheIssuerOfTheConfiguration() {
        assertThat(environment.getActiveProfiles()).isEmpty();
        assertThat(environment.getProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri"))
                .isEqualTo(TestIssuer.issuer());
    }

    @Test
    void acceptsATokenOfTheIssuerWithTheScope() throws Exception {
        call(TestIssuer.token("reader-1", "bpp.read"))
                .andExpect(status().isOk());
    }

    @Test
    void refusesATokenOfTheIssuerWithoutTheScope() throws Exception {
        call(TestIssuer.token("writer-1", "bpp.plan.write"))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void refusesATokenSignedWithAnotherKey() throws Exception {
        unauthorized(call(TestIssuer.tokenSignedWithAnotherKey("reader-1", "bpp.read")));
    }

    @Test
    void refusesAnExpiredToken() throws Exception {
        unauthorized(call(TestIssuer.expiredToken("reader-1", "bpp.read")));
    }

    @Test
    void refusesATokenOfAnotherIssuer() throws Exception {
        unauthorized(call(TestIssuer.tokenOfAnotherIssuer("reader-1", "bpp.read")));
    }

    @Test
    void refusesARequestWithoutAToken() throws Exception {
        unauthorized(mvc.perform(get(READ_PATH)));
    }

    @Test
    void leavesTheHealthEndpointOpen() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    /**
     * {@code docs/01-architecture.md} section 7: "without a value the application does not start". The whole
     * application, on the same database and without any test configuration, in the default profile and with
     * no {@code issuer-uri}.
     */
    @Test
    void doesNotStartWithoutAnIssuer() {
        HikariDataSource database = Objects.requireNonNull(unwrap(dataSource));
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.datasource.url", database.getJdbcUrl());
        properties.put("spring.datasource.username", database.getUsername());
        properties.put("spring.datasource.password", database.getPassword());
        properties.put("server.port", "0");
        properties.put("spring.main.banner-mode", "off");
        properties.put("spring.main.register-shutdown-hook", "false");
        properties.put("management.otlp.metrics.export.enabled", "false");
        properties.put("management.tracing.export.enabled", "false");
        properties.put("management.logging.export.otlp.enabled", "false");

        Throwable failure = catchThrowable(() -> new SpringApplicationBuilder(BppApplication.class)
                .properties(properties)
                .initializers(context -> context.getBeanFactory()
                        .registerSingleton("excludeTestClasses", new ExcludeTestClasses()))
                .run()
                .close());

        assertThat(failure).as("the application started without an issuer").isNotNull();
        Throwable cause = failure;
        while (!(cause instanceof NoSuchBeanDefinitionException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertThat(cause).isInstanceOf(NoSuchBeanDefinitionException.class);
        assertThat(((NoSuchBeanDefinitionException) cause).getBeanType()).isEqualTo(JwtDecoder.class);
    }

    private ResultActions call(String token) throws Exception {
        return mvc.perform(get(READ_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private static void unauthorized(ResultActions result) throws Exception {
        result.andExpect(ProblemMatchers.problem(401, "unauthorized"))
                .andExpect(response -> assertThat(response.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
                        .startsWith("Bearer"));
    }

    private static HikariDataSource unwrap(DataSource dataSource) {
        try {
            return dataSource.unwrap(HikariDataSource.class);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Keeps the started application to the main code. Component scanning of {@code com.example.bpp} would
     * otherwise also find the test configurations under {@code src/test} (in a test context Spring Boot
     * excludes them itself), among them the shared container, which a failed start would stop.
     */
    static final class ExcludeTestClasses extends TypeExcludeFilter {

        private static final String TEST_CLASSES = Objects.requireNonNull(FakeExternalSystems.class
                .getProtectionDomain().getCodeSource().getLocation()).toString();

        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().toString().startsWith(TEST_CLASSES);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ExcludeTestClasses;
        }

        @Override
        public int hashCode() {
            return ExcludeTestClasses.class.hashCode();
        }
    }
}
