package com.example.bpp.integration.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.platform.BppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The HTTP optimizer is a bean in http mode only; in greedy mode the deployment module's heuristic is the one bean. */
class DeploymentOptimizerConfigurationTests {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(BppProperties.class)
    static class Infrastructure {

        @Bean
        RestClient.Builder restClientBuilder() {
            return RestClient.builder();
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapper.builder().build();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(Infrastructure.class, DeploymentOptimizerConfiguration.class);

    @Test
    void createsTheHttpOptimizerInHttpMode() {
        runner.withPropertyValues("bpp.deployment.optimizer.mode=http",
                        "bpp.deployment.optimizer.base-url=https://solver.example.test")
                .run(context -> assertThat(context).hasSingleBean(DeploymentOptimizer.class)
                        .getBean(DeploymentOptimizer.class).isInstanceOf(HttpDeploymentOptimizer.class));
    }

    @Test
    void createsNothingInGreedyModeOrByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(DeploymentOptimizer.class));
        runner.withPropertyValues("bpp.deployment.optimizer.mode=greedy")
                .run(context -> assertThat(context).doesNotHaveBean(DeploymentOptimizer.class));
    }
}
