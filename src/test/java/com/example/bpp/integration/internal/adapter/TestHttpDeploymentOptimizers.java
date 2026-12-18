package com.example.bpp.integration.internal.adapter;

import com.example.bpp.deployment.DeploymentOptimizer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The HTTP optimizer for tests of other packages, on a given builder (for example one bound to a mock server). */
public final class TestHttpDeploymentOptimizers {

    private TestHttpDeploymentOptimizers() {}

    public static DeploymentOptimizer on(RestClient.Builder builder, JsonMapper json) {
        return new HttpDeploymentOptimizer(HttpDeploymentOptimizer.api(builder.build()), json);
    }
}
