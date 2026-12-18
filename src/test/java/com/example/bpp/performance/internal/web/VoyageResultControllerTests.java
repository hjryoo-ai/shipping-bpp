package com.example.bpp.performance.internal.web;

import static com.example.bpp.voyage.VoyageTestData.OPS;
import static com.example.bpp.voyage.VoyageTestData.T1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.masterdata.FuelPrices;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.performance.PerformanceTestData;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.planning.PlanningTestData;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import com.example.bpp.voyage.VoyageIngestion;
import com.example.bpp.voyage.VoyageTestData;
import com.example.bpp.voyage.Voyages;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code GET /api/v1/voyages/{voyageId}/result} ({@code getVoyageResult}). */
@IntegrationTest
class VoyageResultControllerTests {

    /** The example of {@code docs/06-testing.md} section 3: 900 t x 600 USD of bunker, 30 days from the dates. */
    private static final String EXAMPLE = """
            {
              "lines": [
                { "accountCode": "REV_FREIGHT",  "value": "3000000", "currency": "USD" },
                { "accountCode": "COST_PORT",    "value": "80000",   "currency": "USD" },
                { "accountCode": "COST_CANAL",   "value": "250000",  "currency": "USD" },
                { "accountCode": "COST_CHARTER", "value": "1200000", "currency": "USD" }
              ],
              "bunker": { "tons": "900", "fuelGrade": "VLSFO" }
            }
            """;

    private static final String ZERO_FIGURES_30_DAYS = """
            {"revenue":"0.00","voyageCost":"0.00","vesselCost":"0.00","result":"0.00","days":"30.00",\
            "resultPerDay":"0.00","tcePerDay":"0.00","utilization":"0.0000"}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    VoyageIngestion ingestion;

    @Autowired
    Voyages voyages;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    FuelPrices fuelPrices;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    PlanVersions planVersions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    long voyageId;
    long version;
    long rates;

    @BeforeEach
    void voyage() {
        new VoyageTestData(vessels, trades, jdbc).masterData();
        // EU2701A: vessel 9000001 (6500 CEU), departs 2027-01-06, arrives 2027-02-05: 30 days.
        ingestion.ingest(OPS, VoyageTestData.record("V-1", "EU2701A", T1));
        voyageId = voyages.findByVoyageNo("EU2701A").orElseThrow().id();
        fuelPrices.put(List.of(new FuelPriceView(Period.of(2027, 1), FuelGrade.VLSFO, Money.usd("600"))));
        PlanningTestData planning = new PlanningTestData(trades, fxRateSets, planVersions, jdbc);
        rates = planning.budgetRates();
        version = planning.draft("FY2027-BUDGET-V1", rates);
    }

    @Test
    void getVoyageResultRejectsARequestWithoutToken() throws Exception {
        mvc.perform(result(voyageId, version)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getVoyageResultRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(result(voyageId, version).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getVoyageResult", 403);
    }

    @Test
    @DisplayName("INV-V1 문서의 항차 채산 예시가 API로 그대로 나온다")
    void theExampleOfTheTestingDocumentThroughTheApi() throws Exception {
        putEstimate(EXAMPLE);

        String body = mvc.perform(result(voyageId, version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo("""
                {"voyageId":%d,"estimate":{"revenue":"3000000.00","voyageCost":"870000.00","vesselCost":"1200000.00",\
                "result":"930000.00","days":"30.00","resultPerDay":"31000.00","tcePerDay":"71000.00",\
                "utilization":"0.0000"},"actual":%s}""".formatted(voyageId, ZERO_FIGURES_30_DAYS));
        OpenApiContract.assertMatchesResponse(body, "getVoyageResult", 200);
    }

    @Test
    void theActualSideSumsTheLinesLinkedToTheVoyageWithTheDepartureMonthRate() throws Exception {
        PerformanceTestData data = new PerformanceTestData(jdbc, dataSource);
        data.actualLine("a-1", "2027-01", "KR-EU", "REV_FREIGHT", "2000000", "USD", "EU2701A");
        data.actualLine("a-2", "2027-02", "KR-EU", "REV_FREIGHT", "1000000", "USD", "EU2701A");
        // February line, January rate: 100,000,000 KRW x 0.0007 = 70,000.00 (there is no February rate).
        data.actualLine("a-3", "2027-02", "KR-EU", "COST_PORT", "100000000", "KRW", "EU2701A");
        data.actualLine("a-4", "2027-01", "KR-EU", "COST_CANAL", "200000", "EUR", "EU2701A");
        data.actualLine("a-5", "2027-01", "KR-EU", "COST_CHARTER", "1240000", "USD", "EU2701A");
        data.actualLine("a-6", "2027-01", "KR-EU", "VOL_CEU", "3000", null, "EU2701A");
        data.actualLine("a-7", "2027-01", "KR-EU", "VOL_CEU", "2850", null, "EU2701A");
        data.actualLine("a-8", "2027-01", "KR-EU", "DAYS_VOYAGE", "31", null, "EU2701A");
        // Not linked to the voyage: left out.
        data.actualLine("a-9", "2027-01", "KR-EU", "REV_FREIGHT", "999", "USD", null);

        mvc.perform(result(voyageId, version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"actual":{"revenue":"3000000.00","voyageCost":"290000.00","vesselCost":"1240000.00",
                         "result":"1470000.00","days":"31.00","resultPerDay":"47419.35","tcePerDay":"87419.35",
                         "utilization":"0.9000"}}
                        """, JsonCompareMode.LENIENT));
    }

    @Test
    void aDaysLineOfTheEstimateWinsOverTheDates() throws Exception {
        putEstimate("""
                {"lines":[{"accountCode":"REV_FREIGHT","value":"1000","currency":"EUR"},
                          {"accountCode":"DAYS_VOYAGE","value":"8"},
                          {"accountCode":"VOL_CEU","value":"6500"}]}
                """);

        mvc.perform(result(voyageId, version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"estimate":{"revenue":"1100.00","result":"1100.00","days":"8.00","resultPerDay":"137.50",
                         "tcePerDay":"137.50","utilization":"1.0000"}}
                        """, JsonCompareMode.LENIENT));
    }

    @Test
    void aVoyageWithoutLinesHasZeroFigures() throws Exception {
        mvc.perform(result(voyageId, version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().string("""
                        {"voyageId":%d,"estimate":%s,"actual":%s}""".formatted(voyageId, ZERO_FIGURES_30_DAYS,
                        ZERO_FIGURES_30_DAYS)));
    }

    @Test
    @DisplayName("INV-K1 일수가 0인 항차의 일당 값은 null이다")
    void aSameDayVoyageHasNullPerDayValues() throws Exception {
        ingestion.ingest(OPS, VoyageTestData.record("V-2", "NA2701A", "KR-NA", "2027-01-10", "2027-01-10"));
        long sameDay = voyages.findByVoyageNo("NA2701A").orElseThrow().id();

        String body = mvc.perform(result(sameDay, version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estimate.days").value("0.00"))
                .andExpect(jsonPath("$.estimate.resultPerDay").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.estimate.tcePerDay").value(org.hamcrest.Matchers.nullValue()))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getVoyageResult", 200);
    }

    @Test
    void answersFxRateMissingWhenALineHasNoRateForTheDepartureMonth() throws Exception {
        putEstimate("""
                {"lines":[{"accountCode":"COST_PORT","value":"1000","currency":"JPY"}]}
                """);
        new PerformanceTestData(jdbc, dataSource)
                .actualLine("a-1", "2027-01", "KR-EU", "COST_PORT", "1", "GBP", "EU2701A");

        String body = mvc.perform(result(voyageId, version).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(422, "fx-rate-missing"))
                .andExpect(content().json("""
                        {"errors":[{"message":"No FX rate for GBP in 2027-01"},{"message":"No FX rate for JPY in 2027-01"}]}
                        """, JsonCompareMode.LENIENT))
                .andExpect(jsonPath("$.errors.length()").value(2))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getVoyageResult", 422);
    }

    @Test
    void anUnknownVoyageIsNotFoundAndAnUnknownPlanVersionIsAValidationError() throws Exception {
        mvc.perform(result(voyageId + 100, version).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"));

        mvc.perform(result(voyageId, version + 100).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("planVersionId"));

        mvc.perform(get("/api/v1/voyages/{voyageId}/result", voyageId).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("planVersionId"));
    }

    private void putEstimate(String body) throws Exception {
        mvc.perform(put("/api/v1/voyages/{voyageId}/estimate", voyageId).contentType(MediaType.APPLICATION_JSON)
                        .content(body).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());
    }

    private static MockHttpServletRequestBuilder result(long voyageId, long planVersionId) {
        return get("/api/v1/voyages/{voyageId}/result", voyageId).param("planVersionId", Long.toString(planVersionId));
    }
}
