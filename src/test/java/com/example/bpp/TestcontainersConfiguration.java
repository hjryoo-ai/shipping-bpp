package com.example.bpp;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The one PostgreSQL container shared by every integration test.
 *
 * <p>The container is a static singleton, so application contexts with different configurations
 * (for example a mock web environment and a real server) reuse the same database instead of
 * starting a container each. Spring starts it on first use; starting a running container is a
 * no-op. Spring closes it when a context closes, which happens when the test JVM exits. Avoid
 * {@code @DirtiesContext}: closing one context would stop the container under the others.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:19");

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE);

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return POSTGRES;
    }
}
