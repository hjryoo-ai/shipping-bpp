package com.example.bpp.integration.internal.adapter;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.platform.BppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The HTTP optimizer when {@code bpp.deployment.optimizer.mode=http}. In {@code greedy} mode (the default)
 * this bean does not exist and the deployment module's heuristic is the only {@link DeploymentOptimizer}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "bpp.deployment.optimizer", name = "mode", havingValue = "http")
class DeploymentOptimizerConfiguration {

    @Bean
    DeploymentOptimizer httpDeploymentOptimizer(BppProperties properties, RestClient.Builder restClientBuilder,
            JsonMapper json) {
        return HttpDeploymentOptimizer.create(properties.deployment().optimizer().baseUrl(), restClientBuilder, json);
    }
}
