package com.example.bpp.support;

import com.example.bpp.TestcontainersConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

/**
 * The second shared context: the default (production) profile with every external system switched on by
 * configuration and pointed at {@link FakeExternalSystems}. No {@code test} profile, so:
 *
 * <ul>
 *   <li>JWTs are checked by Spring Boot's decoder for {@code issuer-uri}, against {@link TestIssuer};
 *   <li>the sources {@code ops}, {@code cargo} and {@code finance} are in {@code http} mode ({@code crm} and
 *       {@code market} stay {@code disabled}), the optimizer is in {@code http} mode.
 * </ul>
 *
 * <p>Only OTLP export is switched off (the default profile would send to {@code localhost:4318}). Database,
 * clock, test helpers and the reset before each test are the same as {@link IntegrationTest}; both contexts
 * use the one PostgreSQL container, so tests never rely on each other's data. Every class with only this
 * annotation shares one context. Do not add {@code @DirtiesContext}, {@code @TestPropertySource},
 * {@code @MockitoBean} or imports. The server's port is free and chosen at start, so the properties come
 * from {@link Initializer}, not from the annotation.
 *
 * <p>Retries of the source adapter really wait here (1, 2 and 4 seconds): script 4xx answers, not 5xx,
 * for failing sources.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestSupportConfiguration.class})
@ContextConfiguration(initializers = DefaultProfileTest.Initializer.class)
@ExtendWith({ResetTestStateExtension.class, FakeExternalSystems.ResetExtension.class})
public @interface DefaultProfileTest {

    /** Points the issuer, the HTTP sources and the optimizer at {@link FakeExternalSystems}. */
    final class Initializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        @Override
        public void initialize(ConfigurableApplicationContext context) {
            String base = FakeExternalSystems.baseUrl().toString();
            TestPropertyValues.of(
                            "spring.security.oauth2.resourceserver.jwt.issuer-uri=" + TestIssuer.issuer(),
                            "bpp.integration.sources.ops.mode=http",
                            "bpp.integration.sources.ops.base-url=" + base + FakeExternalSystems.SOURCES + "ops",
                            "bpp.integration.sources.cargo.mode=http",
                            "bpp.integration.sources.cargo.base-url=" + base + FakeExternalSystems.SOURCES + "cargo",
                            "bpp.integration.sources.finance.mode=http",
                            "bpp.integration.sources.finance.base-url=" + base + FakeExternalSystems.SOURCES + "finance",
                            "bpp.deployment.optimizer.mode=http",
                            "bpp.deployment.optimizer.base-url=" + base + FakeExternalSystems.OPTIMIZER,
                            "management.otlp.metrics.export.enabled=false",
                            "management.tracing.export.enabled=false",
                            "management.logging.export.otlp.enabled=false")
                    .applyTo(context);
        }
    }
}
