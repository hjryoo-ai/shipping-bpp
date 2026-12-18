package com.example.bpp.support;

import com.example.bpp.platform.JobService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** Test-only beans. Imported by {@link IntegrationTest}. */
@TestConfiguration(proxyBeanMethods = false)
public class TestSupportConfiguration {

    /** Replaces the application clock everywhere {@code Clock} is injected. */
    @Bean
    @Primary
    TestClock testClock() {
        return new TestClock();
    }

    /**
     * Accepts tokens from {@link TestJwts#bearer}; rejects everything else with 401. Test profile only: the
     * default profile of {@link DefaultProfileTest} keeps Spring Boot's decoder for the issuer.
     */
    @Bean
    @Profile("test")
    JwtDecoder testJwtDecoder() {
        return TestJwts.decoder();
    }

    @Bean
    DatabaseCleaner databaseCleaner(JdbcClient jdbc) {
        return new DatabaseCleaner(jdbc);
    }

    @Bean
    JobAwaiter jobAwaiter(JobService jobs) {
        return new JobAwaiter(jobs);
    }

    /** Added to the auto-configured {@code SdkTracerProvider} with the other {@code SpanProcessor} beans. */
    @Bean
    RecordingSpanProcessor recordingSpanProcessor() {
        return new RecordingSpanProcessor();
    }
}
