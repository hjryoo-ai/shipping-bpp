package com.example.bpp.platform.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.platform.BppProperties;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestClock;
import com.example.bpp.support.TestJwts;
import java.math.BigDecimal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** Wiring of the platform module in the running application. */
@IntegrationTest
class SecurityTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    Clock clock;

    @Autowired
    JsonMapper json;

    @Autowired
    BppProperties properties;

    @Test
    void healthIsTheOnlyOpenEndpoint() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/info")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
        mvc.perform(get("/api/v1/accounts")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void anUnknownPathIsNotFoundForAnAuthenticatedCaller() throws Exception {
        mvc.perform(get("/api/v1/no-such-thing").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"));
    }

    @Test
    void theApplicationClockIsTheTestClock() {
        assertThat(clock).isInstanceOf(TestClock.class);
        assertThat(clock.instant()).isEqualTo(TestClock.DEFAULT_INSTANT);
    }

    @Test
    void theApplicationJsonMapperWritesDecimalsAsPlainStrings() {
        assertThat(json.writeValueAsString(new BigDecimal("1E+3"))).isEqualTo("\"1000\"");
    }

    @Test
    void theApplicationBindsTheBppProperties() {
        assertThat(properties.plan().maxLinesPerRequest()).isEqualTo(5000);
        assertThat(properties.integration().chunkSize()).isEqualTo(500);
    }
}
