package com.example.bpp.platform.internal.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The scope is checked before the request is bound and validated ({@code docs/01-architecture.md} section 7):
 * a caller without the endpoint's scope gets {@code 403 forbidden} without {@code errors} for a malformed
 * request, and a caller with the scope gets the usual {@code 400}.
 */
@IntegrationTest
class AuthorizationBeforeValidationTests {

    @Autowired
    MockMvc mvc;

    /**
     * @param request a fresh request each time
     * @param scope the endpoint's scope
     * @param otherScope a scope that does not grant the endpoint
     * @param statusWithScope what a caller with the scope gets
     */
    record Case(String name, Supplier<MockHttpServletRequestBuilder> request, String scope, String otherScope,
            int statusWithScope, String codeWithScope) {

        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Case> malformedRequests() {
        return Stream.of(
                write("createVessel with invalid fields", () -> json(post("/api/v1/vessels"),
                        "{\"imoNumber\": \"12\", \"name\": \"\", \"capacityCeu\": 0, \"ownership\": \"OWNED\"}"),
                        "bpp.masterdata.write"),
                write("createVessel with broken JSON", () -> json(post("/api/v1/vessels"), "{\"imoNumber\": "),
                        "bpp.masterdata.write"),
                write("createVessel with a field of the wrong type", () -> json(post("/api/v1/vessels"),
                        "{\"imoNumber\": \"9000011\", \"name\": \"A\", \"capacityCeu\": \"many\", \"ownership\": \"OWNED\"}"),
                        "bpp.masterdata.write"),
                write("putFxRates with an empty array", () -> json(put("/api/v1/fx-rate-sets/1/rates"), "[]"),
                        "bpp.masterdata.write"),
                write("putFxRates with a path variable of the wrong type",
                        () -> json(put("/api/v1/fx-rate-sets/abc/rates"), "[]"), "bpp.masterdata.write"),
                write("createPlanVersion with broken JSON", () -> json(post("/api/v1/plan-versions"), "{"),
                        "bpp.plan.write"),
                write("putPlanLines with a path variable of the wrong type",
                        () -> json(put("/api/v1/plan-versions/abc/lines"), "{\"lines\": []}"), "bpp.plan.write"),
                write("optimizeDeployment with periods of the wrong type",
                        () -> json(post("/api/v1/plan-versions/1/deployment/optimize"), "{\"periods\": \"2027-04\"}"),
                        "bpp.plan.write"),
                write("confirmPlanVersion with a path variable of the wrong type",
                        () -> post("/api/v1/plan-versions/abc/confirm"), "bpp.plan.confirm"),
                write("closePeriod with a bad month and no planVersionId",
                        () -> json(post("/api/v1/closings/2027-13"), "{}"), "bpp.close"),
                write("startLoad with broken JSON", () -> json(post("/api/v1/integration/loads"), "[1,"),
                        "bpp.integration"),
                read("getVariance with parameters of the wrong type", () -> get("/api/v1/performance/variance")
                        .param("planVersionId", "abc").param("from", "2027-1").param("to", "2027-01")),
                read("getKpis without parameters", () -> get("/api/v1/performance/kpis")),
                read("listVoyages with a negative page", () -> get("/api/v1/voyages").param("page", "-1")),
                read("listVoyages with a size of the wrong type", () -> get("/api/v1/voyages").param("size", "abc")),
                read("listPlanVersions with parameters of the wrong type", () -> get("/api/v1/plan-versions")
                        .param("fiscalYear", "abc").param("status", "NOPE")),
                read("getPlanVersion with a path variable of the wrong type", () -> get("/api/v1/plan-versions/abc")),
                new Case("createVessel with an unsupported content type",
                        () -> post("/api/v1/vessels").contentType(MediaType.TEXT_PLAIN).content("vessel"),
                        "bpp.masterdata.write", "bpp.read", 415, "unsupported-media-type"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedRequests")
    void aCallerWithoutTheScopeIsForbiddenWhateverTheRequestLooksLike(Case c) throws Exception {
        mvc.perform(c.request().get().with(TestJwts.scopes(c.otherScope())))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedRequests")
    void aCallerWithNoScopeAtAllIsForbiddenToo(Case c) throws Exception {
        mvc.perform(c.request().get().with(TestJwts.scopes()))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedRequests")
    void aCallerWithTheScopeGetsTheFormatError(Case c) throws Exception {
        mvc.perform(c.request().get().with(TestJwts.scopes(c.scope())))
                .andExpect(ProblemMatchers.problem(c.statusWithScope(), c.codeWithScope()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedRequests")
    void aRequestWithoutTokenIsStillUnauthorized(Case c) throws Exception {
        mvc.perform(c.request().get()).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    private static Case write(String name, Supplier<MockHttpServletRequestBuilder> request, String scope) {
        return new Case(name, request, scope, "bpp.read", 400, "validation-failed");
    }

    private static Case read(String name, Supplier<MockHttpServletRequestBuilder> request) {
        return new Case(name, request, "bpp.read", "bpp.plan.write", 400, "validation-failed");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
