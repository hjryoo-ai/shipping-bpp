package com.example.bpp.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultMatcher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One check for an error response: the status, {@code application/problem+json}, {@code type} and
 * {@code code} as in {@code docs/01-architecture.md} section 8, and the contract schema {@code Problem}.
 *
 * <pre>
 * mvc.perform(get("/api/v1/jobs/{id}", id)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
 * </pre>
 */
public final class ProblemMatchers {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ProblemMatchers() {}

    public static ResultMatcher problem(int status, String code) {
        return result -> {
            var response = result.getResponse();
            String body = response.getContentAsString();
            assertThat(response.getStatus()).as("status of %s", body).isEqualTo(status);
            assertThat(MediaType.parseMediaType(response.getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .as("content type %s", response.getContentType())
                    .isTrue();
            JsonNode problem = JSON.readTree(body);
            assertThat(problem.get("type").stringValue()).isEqualTo("urn:bpp:problem:" + code);
            assertThat(problem.get("code").stringValue()).isEqualTo(code);
            assertThat(problem.get("status").intValue()).isEqualTo(status);
            OpenApiContract.assertMatches(body, "Problem");
        };
    }
}
