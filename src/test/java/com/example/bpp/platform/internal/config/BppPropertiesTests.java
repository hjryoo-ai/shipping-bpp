package com.example.bpp.platform.internal.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.BppProperties.OptimizerMode;
import com.example.bpp.platform.BppProperties.SourceMode;
import java.net.URI;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Configuration;

class BppPropertiesTests {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(BppProperties.class)
    static class PropertiesOnly {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(PropertiesOnly.class);

    @Test
    void usesTheDocumentedDefaults() {
        runner.run(context -> {
            BppProperties properties = context.getBean(BppProperties.class);
            assertThat(properties.plan().maxLinesPerRequest()).isEqualTo(5000);
            assertThat(properties.integration().chunkSize()).isEqualTo(500);
            assertThat(properties.integration().sources().ops().mode()).isEqualTo(SourceMode.DISABLED);
            assertThat(properties.integration().sources().market().cron()).isNull();
            assertThat(properties.deployment().optimizer().mode()).isEqualTo(OptimizerMode.GREEDY);
        });
    }

    @Test
    void bindsEverySetting() {
        runner.withPropertyValues(
                        "bpp.plan.max-lines-per-request=10",
                        "bpp.integration.chunk-size=50",
                        "bpp.integration.sources.cargo.mode=file",
                        "bpp.integration.sources.cargo.inbox-dir=/var/bpp/inbox/cargo",
                        "bpp.integration.sources.cargo.cron=0 0 2 * * *",
                        "bpp.integration.sources.finance.mode=http",
                        "bpp.integration.sources.finance.base-url=https://finance.example.test",
                        "bpp.deployment.optimizer.mode=http",
                        "bpp.deployment.optimizer.base-url=https://solver.example.test")
                .run(context -> {
                    BppProperties properties = context.getBean(BppProperties.class);
                    assertThat(properties.plan().maxLinesPerRequest()).isEqualTo(10);
                    assertThat(properties.integration().chunkSize()).isEqualTo(50);
                    BppProperties.Source cargo = properties.integration().sources().cargo();
                    assertThat(cargo.mode()).isEqualTo(SourceMode.FILE);
                    assertThat(cargo.inboxDir()).isEqualTo(Path.of("/var/bpp/inbox/cargo"));
                    assertThat(cargo.cron()).isEqualTo("0 0 2 * * *");
                    assertThat(properties.integration().sources().finance().baseUrl())
                            .isEqualTo(URI.create("https://finance.example.test"));
                    assertThat(properties.deployment().optimizer().baseUrl())
                            .isEqualTo(URI.create("https://solver.example.test"));
                });
    }

    @Test
    void rejectsFileModeWithoutInboxDir() {
        runner.withPropertyValues("bpp.integration.sources.ops.mode=file")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("inbox-dir is required"));
    }

    @Test
    void rejectsHttpModeWithoutBaseUrl() {
        runner.withPropertyValues("bpp.integration.sources.market.mode=http")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("base-url is required"));
        runner.withPropertyValues("bpp.deployment.optimizer.mode=http")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("base-url is required"));
    }

    /** docs/01-architecture.md section 9: secrets never sit in a base-url, and the error does not repeat it. */
    @Test
    void rejectsABaseUrlWithCredentials() {
        for (String url : new String[] {
                "https://bpp:s3cr3t@finance.example.test", "https://bpp@finance.example.test",
                "https://bpp:s3cr3t@finance_host.example.test"}) {
            runner.withPropertyValues("bpp.integration.sources.finance.mode=http",
                            "bpp.integration.sources.finance.base-url=" + url)
                    .run(context -> assertThat(context).getFailure().rootCause()
                            .hasMessageContaining("base-url must not contain credentials")
                            .message().doesNotContain("s3cr3t"));
            runner.withPropertyValues("bpp.deployment.optimizer.mode=http", "bpp.deployment.optimizer.base-url=" + url)
                    .run(context -> assertThat(context).getFailure().rootCause()
                            .hasMessageContaining("base-url must not contain credentials")
                            .message().doesNotContain("s3cr3t"));
        }
        // Checked even when the mode does not use the address yet.
        runner.withPropertyValues("bpp.integration.sources.ops.base-url=https://bpp:s3cr3t@ops.example.test")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsAnInvalidCron() {
        runner.withPropertyValues("bpp.integration.sources.ops.cron=every night")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("cron"));
    }

    @Test
    void rejectsANonPositiveLimit() {
        runner.withPropertyValues("bpp.plan.max-lines-per-request=0").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("bpp.integration.chunk-size=0").run(context -> assertThat(context).hasFailed());
    }
}
