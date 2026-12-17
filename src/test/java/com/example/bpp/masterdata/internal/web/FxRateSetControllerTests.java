package com.example.bpp.masterdata.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code /api/v1/fx-rate-sets} ({@code listFxRateSets}, {@code createFxRateSet}) and
 * {@code /api/v1/fx-rate-sets/{fxRateSetId}/rates} ({@code listFxRates}, {@code putFxRates}).
 */
@IntegrationTest
class FxRateSetControllerTests {

    private static final String SET = """
            {"code":"FY2027-BUDGET","description":"Budget rates for fiscal year 2027"}
            """;

    private static final String RATES = """
            [
              {"period":"2027-01","currency":"KRW","rateToUsd":"0.0007"},
              {"period":"2027-01","currency":"EUR","rateToUsd":"1.1"}
            ]
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FxRateSets fxRateSets;

    // listFxRateSets

    @Test
    void listFxRateSetsRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/fx-rate-sets")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listFxRateSetsRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/fx-rate-sets").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listFxRateSets", 403);
    }

    @Test
    void listsSetsOrderedByCodeWithoutRates() throws Exception {
        long budget = createSet(SET);
        long forecast = createSet("""
                {"code":"FY2027-FC-Q1"}
                """);
        putRates(budget, RATES);
        fxRateSets.lock(budget);

        String body = mvc.perform(get("/api/v1/fx-rate-sets").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [
                          {"id":%d,"code":"FY2027-BUDGET","description":"Budget rates for fiscal year 2027","locked":true},
                          {"id":%d,"code":"FY2027-FC-Q1","description":null,"locked":false}
                        ]
                        """.formatted(budget, forecast), JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesArrayOf(body, "FxRateSet");
        OpenApiContract.assertMatchesResponse(body, "listFxRateSets", 200);
    }

    // createFxRateSet

    @Test
    void createFxRateSetRejectsARequestWithoutToken() throws Exception {
        mvc.perform(post("/api/v1/fx-rate-sets").contentType(MediaType.APPLICATION_JSON).content(SET))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void createFxRateSetRejectsATokenWithoutTheWriteScope() throws Exception {
        mvc.perform(post("/api/v1/fx-rate-sets").with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content(SET))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        assertThat(count("fx_rate_set")).isZero();
    }

    @Test
    void createsAnUnlockedSet() throws Exception {
        String body = mvc.perform(write(post("/api/v1/fx-rate-sets")).content(SET))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.code").value("FY2027-BUDGET"))
                .andExpect(jsonPath("$.description").value("Budget rates for fiscal year 2027"))
                .andExpect(jsonPath("$.locked").value(false))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatches(SET, "FxRateSetInput");
        OpenApiContract.assertMatches(body, "FxRateSet");
        OpenApiContract.assertMatchesResponse(body, "createFxRateSet", 201);
    }

    @Test
    void rejectsADuplicateSetCodeAsValidationFailed() throws Exception {
        createSet(SET);

        String body = mvc.perform(write(post("/api/v1/fx-rate-sets")).content("""
                        {"code":"FY2027-BUDGET"}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].pointer").value("code"))
                .andExpect(jsonPath("$.errors[0].message").value("An FX rate set with code FY2027-BUDGET already exists"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "createFxRateSet", 400);
        assertThat(count("fx_rate_set")).isOne();
    }

    @Test
    void rejectsAnInvalidSet() throws Exception {
        String body = mvc.perform(write(post("/api/v1/fx-rate-sets")).content("""
                        {"code":"","description":"%s"}
                        """.formatted("d".repeat(201))))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder("code", "description");
    }

    // listFxRates

    @Test
    void listFxRatesRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/fx-rate-sets/{id}/rates", 1)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listFxRatesRejectsATokenWithoutTheReadScope() throws Exception {
        long set = createSet(SET);

        mvc.perform(get("/api/v1/fx-rate-sets/{id}/rates", set).with(TestJwts.scopes("bpp.masterdata.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void listsRatesOrderedByPeriodAndCurrencyWithEightDecimals() throws Exception {
        long set = createSet(SET);
        putRates(set, """
                [
                  {"period":"2027-02","currency":"EUR","rateToUsd":"1.12345678"},
                  {"period":"2027-01","currency":"KRW","rateToUsd":"0.0007"},
                  {"period":"2027-01","currency":"EUR","rateToUsd":"1.1"}
                ]
                """);

        String body = mvc.perform(get("/api/v1/fx-rate-sets/{id}/rates", set).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo("""
                [{"period":"2027-01","currency":"EUR","rateToUsd":"1.10000000"},\
                {"period":"2027-01","currency":"KRW","rateToUsd":"0.00070000"},\
                {"period":"2027-02","currency":"EUR","rateToUsd":"1.12345678"}]""");
        OpenApiContract.assertMatchesArrayOf(body, "FxRate");
        OpenApiContract.assertMatchesResponse(body, "listFxRates", 200);
    }

    @Test
    void listsNoRatesOfAnEmptySet() throws Exception {
        long set = createSet(SET);

        mvc.perform(get("/api/v1/fx-rate-sets/{id}/rates", set).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().string("[]"));
    }

    @Test
    void listFxRatesAnswersNotFoundForAnUnknownSet() throws Exception {
        String body = mvc.perform(get("/api/v1/fx-rate-sets/{id}/rates", 999).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andExpect(jsonPath("$.detail").value("FX rate set 999 not found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listFxRates", 404);
    }

    @Test
    void listFxRatesRejectsANonNumericId() throws Exception {
        mvc.perform(get("/api/v1/fx-rate-sets/{id}/rates", "abc").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("fxRateSetId"));
    }

    // putFxRates

    @Test
    void putFxRatesRejectsARequestWithoutToken() throws Exception {
        long set = createSet(SET);

        mvc.perform(put("/api/v1/fx-rate-sets/{id}/rates", set).contentType(MediaType.APPLICATION_JSON).content(RATES))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void putFxRatesRejectsATokenWithoutTheWriteScope() throws Exception {
        long set = createSet(SET);

        mvc.perform(put("/api/v1/fx-rate-sets/{id}/rates", set).with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content(RATES))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        assertThat(count("fx_rate")).isZero();
    }

    @Test
    void savesRatesWithoutABody() throws Exception {
        long set = createSet(SET);

        mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content(RATES))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        OpenApiContract.assertMatchesArrayOf(RATES, "FxRate");
        assertThat(rates(set)).containsExactly("2027-01 EUR 1.10000000", "2027-01 KRW 0.00070000");
    }

    @Test
    void overwritesNamedRatesAndKeepsTheOthers() throws Exception {
        long set = createSet(SET);
        putRates(set, RATES);

        putRates(set, """
                [
                  {"period":"2027-01","currency":"EUR","rateToUsd":"1.08"},
                  {"period":"2027-02","currency":"EUR","rateToUsd":"1.09"}
                ]
                """);

        assertThat(rates(set)).containsExactly(
                "2027-01 EUR 1.08000000", "2027-01 KRW 0.00070000", "2027-02 EUR 1.09000000");
    }

    @Test
    void writesOnlyTheAddressedSet() throws Exception {
        long budget = createSet(SET);
        long forecast = createSet("""
                {"code":"FY2027-FC-Q1"}
                """);

        putRates(forecast, RATES);

        assertThat(rates(budget)).isEmpty();
        assertThat(rates(forecast)).hasSize(2);
    }

    @Test
    @DisplayName("INV-M1 잠긴 환율표의 환율은 바꿀 수 없다")
    void rejectsRateChangesOnALockedSet() throws Exception {
        long set = createSet(SET);
        putRates(set, RATES);
        fxRateSets.lock(set);

        String body = mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content("""
                        [
                          {"period":"2027-01","currency":"EUR","rateToUsd":"1.2"},
                          {"period":"2027-03","currency":"EUR","rateToUsd":"1.3"}
                        ]
                        """))
                .andExpect(ProblemMatchers.problem(409, "fx-rate-set-locked"))
                .andExpect(jsonPath("$.detail").value("FX rate set FY2027-BUDGET is locked"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putFxRates", 409);
        assertThat(rates(set)).containsExactly("2027-01 EUR 1.10000000", "2027-01 KRW 0.00070000");
        assertThat(jdbc.sql("select locked from fx_rate_set where id = :id").param("id", set).query(Boolean.class).single())
                .isTrue();
    }

    @Test
    @DisplayName("INV-M1 잠긴 환율표는 형식이 맞지 않는 요청에도 바뀌지 않는다")
    void keepsALockedSetUnchangedWhateverTheRequest() throws Exception {
        long set = createSet(SET);
        putRates(set, RATES);
        fxRateSets.lock(set);

        // A request that is valid in form but names a rate twice: the lock is reported, nothing is written.
        mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content("""
                        [
                          {"period":"2027-01","currency":"EUR","rateToUsd":"1.2"},
                          {"period":"2027-01","currency":"EUR","rateToUsd":"1.3"}
                        ]
                        """))
                .andExpect(ProblemMatchers.problem(409, "fx-rate-set-locked"));

        assertThat(rates(set)).containsExactly("2027-01 EUR 1.10000000", "2027-01 KRW 0.00070000");
    }

    @Test
    void putFxRatesAnswersNotFoundForAnUnknownSet() throws Exception {
        mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", 999)).content(RATES))
                .andExpect(ProblemMatchers.problem(404, "not-found"));

        assertThat(count("fx_rate")).isZero();
    }

    @Test
    void reportsEveryInvalidRateWithItsIndex() throws Exception {
        long set = createSet(SET);

        String body = mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content("""
                        [
                          {"period":"2027-01","currency":"EUR","rateToUsd":"1.1"},
                          {"period":"2027-01","currency":"eur","rateToUsd":"0"},
                          {"currency":"KRW","rateToUsd":"0.000700001"}
                        ]
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder(
                "[1].currency", "[1].rateToUsd", "[2].period", "[2].rateToUsd");
        OpenApiContract.assertMatchesResponse(body, "putFxRates", 400);
        assertThat(count("fx_rate")).isZero();
    }

    @Test
    void rejectsAnEmptyList() throws Exception {
        long set = createSet(SET);

        mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content("[]"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"));
    }

    @Test
    void rejectsANullItem() throws Exception {
        long set = createSet(SET);

        String body = mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content("""
                        [{"period":"2027-01","currency":"EUR","rateToUsd":"1.1"}, null]
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactly("[1]");
    }

    @Test
    void rejectsARateWrittenAsAJsonNumber() throws Exception {
        long set = createSet(SET);

        mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content("""
                        [{"period":"2027-01","currency":"EUR","rateToUsd":1.1}]
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("[0].rateToUsd"));
    }

    @Test
    void rejectsTheSameRateNamedTwiceAndAnUnknownCurrency() throws Exception {
        long set = createSet(SET);

        String body = mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content("""
                        [
                          {"period":"2027-01","currency":"EUR","rateToUsd":"1.1"},
                          {"period":"2027-01","currency":"XYZ","rateToUsd":"2"},
                          {"period":"2027-01","currency":"EUR","rateToUsd":"1.2"}
                        ]
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder("[1].currency", "[2]");
        assertThat(body).contains("duplicates [0] (2027-01 EUR)");
        assertThat(count("fx_rate")).isZero();
    }

    private long createSet(String json) throws Exception {
        String body = mvc.perform(write(post("/api/v1/fx-rate-sets")).content(json))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body).get("id").longValue();
    }

    private void putRates(long set, String json) throws Exception {
        mvc.perform(write(put("/api/v1/fx-rate-sets/{id}/rates", set)).content(json)).andExpect(status().isNoContent());
    }

    private List<String> rates(long set) {
        return jdbc.sql("""
                        select to_char(period, 'YYYY-MM') || ' ' || currency || ' ' || rate_to_usd from fx_rate
                        where fx_rate_set_id = :id order by period, currency
                        """)
                .param("id", set)
                .query(String.class)
                .list();
    }

    private long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.with(TestJwts.scopes("bpp.masterdata.write")).contentType(MediaType.APPLICATION_JSON);
    }

    private static List<String> pointers(String body) {
        return JSON.readTree(body).get("errors").valueStream().map(error -> error.get("pointer").stringValue()).toList();
    }
}
