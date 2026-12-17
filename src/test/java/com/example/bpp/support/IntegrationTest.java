package com.example.bpp.support;

import com.example.bpp.TestcontainersConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * The one configuration for API and module integration tests: the whole application on MockMvc,
 * the shared PostgreSQL container, the {@code test} profile and the test beans of
 * {@link TestSupportConfiguration}.
 *
 * <p>Every test class with only this annotation shares one cached application context. Do not add
 * {@code @MockitoBean}, {@code @TestPropertySource}, extra {@code @Import}s or
 * {@code @DirtiesContext} to a test class: each creates another context, and closing a context stops
 * the shared container.
 *
 * <p>Before each test {@link ResetTestStateExtension} empties the business tables and resets the
 * {@link TestClock}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, TestSupportConfiguration.class})
@ExtendWith(ResetTestStateExtension.class)
public @interface IntegrationTest {}
