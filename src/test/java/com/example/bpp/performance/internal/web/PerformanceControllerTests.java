package com.example.bpp.performance.internal.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.performance.PerformanceTestData;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import javax.sql.DataSource;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code getVariance} and {@code getKpis}: security, request checks, errors. Golden values are in {@code GoldenPerformanceScenarioTests}. */
@IntegrationTest
class PerformanceControllerTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    PerformanceTestData data;
    long version;

    @BeforeEach
    void golden() {
        data = new PerformanceTestData(jdbc, dataSource);
        version = data.golden();
    }

    // getVariance

    @Test
    void getVarianceRejectsARequestWithoutToken() throws Exception {
        mvc.perform(variance("2027-01", "2027-01")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getVarianceRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(variance("2027-01", "2027-01").with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getVariance", 403);
    }

    @Test
    void getVarianceAnswersFxRateMissingWithEveryMonthAndCurrency() throws Exception {
        data.actualLine("jpy-1", "2027-01", "KR-EU", "COST_PORT", "1000", "JPY", null);
        data.actualLine("chf-1", "2027-01", "KR-NA", "COST_PORT", "10", "CHF", null);
        data.actualLine("jpy-2", "2027-01", "KR-NA", "COST_PORT", "2000", "JPY", null);

        String body = mvc.perform(variance("2027-01", "2027-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(422, "fx-rate-missing"))
                .andExpect(content().json("""
                        {"errors":[{"message":"No FX rate for CHF in 2027-01"},{"message":"No FX rate for JPY in 2027-01"}]}
                        """, JsonCompareMode.LENIENT))
                .andExpect(jsonPath("$.errors.length()").value(2))
                .andExpect(jsonPath("$.planValue").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getVariance", 422);
    }

    @Test
    void aMissingRateOfAnotherTradeDoesNotStopAFilteredQuery() throws Exception {
        data.actualLine("jpy-1", "2027-01", "KR-NA", "COST_PORT", "1000", "JPY", null);

        mvc.perform(variance("2027-01", "2027-01").param("tradeCode", "KR-EU").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9));
        mvc.perform(variance("2027-01", "2027-01").param("tradeCode", "KR-NA").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(422, "fx-rate-missing"));
    }

    @Test
    void anUnknownPlanVersionAndAnInvertedRangeAreReportedTogether() throws Exception {
        mvc.perform(get("/api/v1/performance/variance")
                        .param("planVersionId", "999")
                        .param("from", "2027-03")
                        .param("to", "2027-01")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(content().json("""
                        {"errors":[
                          {"pointer":"planVersionId","message":"Unknown plan version 999"},
                          {"pointer":"to","message":"must not be before from (2027-03)"}
                        ]}
                        """, JsonCompareMode.LENIENT))
                .andExpect(jsonPath("$.errors.length()").value(2));
    }

    @Test
    void theRangeFromFromToToCoversAtMostTwelveMonthsBothIncluded() throws Exception {
        mvc.perform(variance("2027-01", "2027-12").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(17));

        mvc.perform(variance("2027-01", "2028-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].pointer").value("to"))
                .andExpect(jsonPath("$.errors[0].message")
                        .value("must be within 12 months of from, both included (2027-12 at the latest)"));
    }

    @Test
    void getKpisAppliesTheSameTwelveMonthRange() throws Exception {
        mvc.perform(kpis("2027-01", "2027-12").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk());

        mvc.perform(kpis("2027-01", "2028-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("to"));
    }

    @Test
    void missingOrMalformedParametersAreValidationErrors() throws Exception {
        mvc.perform(get("/api/v1/performance/variance").param("planVersionId", Long.toString(version))
                        .param("from", "2027-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("to"));

        mvc.perform(variance("2027-1", "2027-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("from"));
    }

    @Test
    void anUnknownTradeOrAMonthWithoutLinesGivesAnEmptyArray() throws Exception {
        mvc.perform(variance("2027-01", "2027-01").param("tradeCode", "KR-XX").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));

        mvc.perform(variance("2027-02", "2027-03").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    void ordersRowsByMonthTradeCodeAndAccountSortOrder() throws Exception {
        long rates = data.fxRateSetOf(version);
        data.rate(rates, "2027-02", "EUR", "1.2");
        data.planLine(version, "2027-02", "KR-NA", "REV_FREIGHT", "100", "USD");
        data.actualLine("feb-1", "2027-02", "KR-EU", "COST_PORT", "10", "EUR", null);
        data.actualLine("feb-2", "2027-02", "KR-EU", "VOL_CEU", "5", null, null);

        mvc.perform(variance("2027-01", "2027-02").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(20))
                .andExpect(jsonPath("$[17].accountCode").value("VOL_CEU"))
                .andExpect(jsonPath("$[17].period").value("2027-02"))
                .andExpect(jsonPath("$[18].accountCode").value("COST_PORT"))
                .andExpect(jsonPath("$[18].actualValue").value("12.00"))
                .andExpect(jsonPath("$[19].tradeCode").value("KR-NA"));
    }

    // getKpis

    @Test
    void getKpisRejectsARequestWithoutToken() throws Exception {
        mvc.perform(kpis("2027-01", "2027-01")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getKpisRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(kpis("2027-01", "2027-01").with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getKpis", 403);
    }

    @Test
    void getKpisAnswersFxRateMissing() throws Exception {
        data.planLine(version, "2027-01", "KR-NA", "COST_CANAL", "100", "GBP");

        String body = mvc.perform(kpis("2027-01", "2027-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(422, "fx-rate-missing"))
                .andExpect(jsonPath("$.errors[0].message").value("No FX rate for GBP in 2027-01"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getKpis", 422);
    }

    @Test
    void getKpisChecksTheRequestLikeGetVariance() throws Exception {
        mvc.perform(get("/api/v1/performance/kpis").param("planVersionId", "999").param("from", "2027-01")
                        .param("to", "2027-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("planVersionId"));

        mvc.perform(kpis("2027-01", "2027-01").param("tradeCode", "KR-XX").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", JsonCompareMode.STRICT));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("INV-K1 분모가 0인 지표는 API에서 null이다")
    void undefinedKpisAreNullPerMonth() throws Exception {
        data.actualLine("feb-1", "2027-02", "KR-EU", "REV_FREIGHT", "500", "USD", null);

        mvc.perform(kpis("2027-01", "2027-02").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(12))
                .andExpect(jsonPath("$[*].period").value(Matchers.contains(
                        "2027-01", "2027-01", "2027-01", "2027-01", "2027-01", "2027-01",
                        "2027-02", "2027-02", "2027-02", "2027-02", "2027-02", "2027-02")))
                .andExpect(content().json("""
                        [{},{},{},{},{},{},
                         {"period":"2027-02","tradeCode":null,"kpiCode":"UTILIZATION","planValue":null,"actualValue":null},
                         {"kpiCode":"NET_FREIGHT_PER_CEU","planValue":null,"actualValue":null},
                         {"kpiCode":"OPERATING_RESULT","planValue":"0.00","actualValue":"500.00"},
                         {"kpiCode":"RESULT_PER_DAY","planValue":null,"actualValue":null},
                         {"kpiCode":"TCE_PER_DAY","planValue":null,"actualValue":null},
                         {"kpiCode":"BUNKER_COST_PER_CEU","planValue":null,"actualValue":null}]
                        """, JsonCompareMode.LENIENT));
    }

    private MockHttpServletRequestBuilder variance(String from, String to) {
        return get("/api/v1/performance/variance")
                .param("planVersionId", Long.toString(version))
                .param("from", from)
                .param("to", to);
    }

    private MockHttpServletRequestBuilder kpis(String from, String to) {
        return get("/api/v1/performance/kpis")
                .param("planVersionId", Long.toString(version))
                .param("from", from)
                .param("to", to);
    }
}
