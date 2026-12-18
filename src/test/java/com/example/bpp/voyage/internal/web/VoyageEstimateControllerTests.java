package com.example.bpp.voyage.internal.web;

import static com.example.bpp.voyage.VoyageTestData.OPS;
import static com.example.bpp.voyage.VoyageTestData.T1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.masterdata.FuelPriceView;
import com.example.bpp.masterdata.FuelPrices;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import com.example.bpp.voyage.VoyageIngestion;
import com.example.bpp.voyage.VoyageRecord;
import com.example.bpp.voyage.VoyageTestData;
import com.example.bpp.voyage.Voyages;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code PUT /api/v1/voyages/{voyageId}/estimate} ({@code putVoyageEstimate}). */
@IntegrationTest
class VoyageEstimateControllerTests {

    /** The example of {@code docs/06-testing.md} section 3 with the bunker as a consumption. */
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
    JdbcClient jdbc;

    long voyageId;

    @BeforeEach
    void voyage() {
        new VoyageTestData(vessels, trades, jdbc).masterData();
        // Departs 2027-01-06.
        ingestion.ingest(OPS, VoyageTestData.record("V-1", "EU2701A", T1));
        voyageId = voyages.findByVoyageNo("EU2701A").orElseThrow().id();
        fuelPrices.put(List.of(
                new FuelPriceView(Period.of(2027, 1), FuelGrade.VLSFO, Money.usd("600")),
                new FuelPriceView(Period.of(2027, 1), FuelGrade.HFO, Money.usd("450.35")),
                new FuelPriceView(Period.of(2027, 2), FuelGrade.VLSFO, Money.usd("650"))));
    }

    @Test
    void putVoyageEstimateRejectsARequestWithoutToken() throws Exception {
        mvc.perform(estimate(voyageId, EXAMPLE)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void putVoyageEstimateRejectsATokenWithoutThePlanWriteScope() throws Exception {
        String body = mvc.perform(estimate(voyageId, EXAMPLE).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putVoyageEstimate", 403);
        assertThat(stored()).isEmpty();
    }

    @Test
    @DisplayName("INV-V1 연료 소모량은 출항 월의 단가로 COST_BUNKER(USD)를 계산해 저장한다")
    void storesTheBunkerConsumptionAsUsdCostOfTheDepartureMonth() throws Exception {
        mvc.perform(estimate(voyageId, EXAMPLE).with(TestJwts.user("planner", "bpp.plan.write")))
                .andExpect(status().isNoContent());

        // 900 t x 600 USD of January (departure 2027-01-06), not the 650 USD of February.
        assertThat(stored()).containsExactly(
                "REV_FREIGHT 3000000.0000 USD planner",
                "COST_BUNKER 540000.0000 USD planner",
                "COST_PORT 80000.0000 USD planner",
                "COST_CANAL 250000.0000 USD planner",
                "COST_CHARTER 1200000.0000 USD planner");
    }

    @Test
    @DisplayName("INV-V1 소모량 환산은 소수 2자리 HALF_UP이다")
    void roundsTheBunkerCostToCents() throws Exception {
        mvc.perform(estimate(voyageId, """
                        {"lines":[],"bunker":{"tons":"0.0125","fuelGrade":"HFO"}}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());

        // 0.0125 t x 450.35 USD = 5.629375 USD
        assertThat(stored()).containsExactly("COST_BUNKER 5.6300 USD test-user");
    }

    @Test
    @DisplayName("INV-V1 출항 월과 등급의 연료 단가가 없으면 400이고 아무것도 바꾸지 않는다")
    void rejectsAConsumptionWithoutFuelPrice() throws Exception {
        mvc.perform(estimate(voyageId, EXAMPLE).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());

        String body = mvc.perform(estimate(voyageId, """
                        {"lines":[{"accountCode":"REV_FREIGHT","value":"1","currency":"USD"}],
                         "bunker":{"tons":"10","fuelGrade":"MGO"}}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(content().json("""
                        {"errors":[{"pointer":"bunker.fuelGrade","message":"No MGO fuel price for 2027-01, the departure month"}]}
                        """, JsonCompareMode.LENIENT))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putVoyageEstimate", 400);
        assertThat(stored()).hasSize(5).contains("COST_BUNKER 540000.0000 USD test-user");
    }

    @Test
    @DisplayName("INV-V2 취소된 항차에는 예상 채산을 입력할 수 없다")
    void rejectsAnEstimateOfACancelledVoyage() throws Exception {
        mvc.perform(estimate(voyageId, EXAMPLE).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());
        VoyageRecord cancelled = new VoyageRecord("V-1", VoyageTestData.T2, false, "EU2701A", "9000001", "KR-EU",
                "KRPTK", "DEBRV", LocalDate.parse("2027-01-06"), LocalDate.parse("2027-02-05"), "CANCELLED");
        ingestion.ingest(OPS, cancelled);

        mvc.perform(estimate(voyageId, """
                        {"lines":[{"accountCode":"REV_FREIGHT","value":"1","currency":"USD"}]}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(content().json("""
                        {"errors":[{"pointer":"voyageId","message":"Voyage EU2701A is CANCELLED; its estimate cannot be changed"}]}
                        """, JsonCompareMode.LENIENT));

        assertThat(stored()).hasSize(5);
    }

    @Test
    void replacesTheWholeEstimate() throws Exception {
        mvc.perform(estimate(voyageId, EXAMPLE).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());

        mvc.perform(estimate(voyageId, """
                        {"lines":[
                          {"accountCode":"COST_BUNKER","value":"400000","currency":"EUR"},
                          {"accountCode":"VOL_CEU","value":"5200.5"},
                          {"accountCode":"DAYS_VOYAGE","value":"31"}
                        ]}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());

        assertThat(stored()).containsExactly(
                "VOL_CEU 5200.5000 - test-user",
                "DAYS_VOYAGE 31.0000 - test-user",
                "COST_BUNKER 400000.0000 EUR test-user");

        mvc.perform(estimate(voyageId, """
                        {"lines":[]}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());
        assertThat(stored()).isEmpty();
    }

    @Test
    void normalizesAmountsToTheCurrencyDigitsLikePlanLines() throws Exception {
        mvc.perform(estimate(voyageId, """
                        {"lines":[
                          {"accountCode":"COST_PORT","value":"1000.5","currency":"KRW"},
                          {"accountCode":"COST_CANAL","value":"10.005","currency":"USD"}
                        ]}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(status().isNoContent());

        assertThat(stored()).containsExactly("COST_PORT 1001.0000 KRW test-user", "COST_CANAL 10.0100 USD test-user");
    }

    @Test
    void reportsEveryProblemAndStoresNothing() throws Exception {
        mvc.perform(estimate(voyageId, """
                        {"lines":[
                          {"accountCode":"REV_FREIGHT","value":"-1","currency":"USD"},
                          {"accountCode":"NOPE","value":"1"},
                          {"accountCode":"VOL_CEU","value":"1.12345"},
                          {"accountCode":"CAP_CEU","value":"1","currency":"USD"},
                          {"accountCode":"COST_PORT","value":"1"},
                          {"accountCode":"COST_CANAL","value":"1","currency":"XXX"},
                          {"accountCode":"REV_FREIGHT","value":"2","currency":"USD"},
                          {"accountCode":"COST_BUNKER","value":"5","currency":"USD"}
                        ],
                         "bunker":{"tons":"-1","fuelGrade":"VLSFO"}}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(content().json("""
                        {"errors":[
                          {"pointer":"lines[0].value","message":"must be zero or greater"},
                          {"pointer":"lines[1].accountCode","message":"Unknown account code NOPE"},
                          {"pointer":"lines[2].value","message":"must have at most 15 integer digits and 4 decimals"},
                          {"pointer":"lines[3].currency","message":"must be empty for CEU account CAP_CEU"},
                          {"pointer":"lines[4].currency","message":"is required for MONEY account COST_PORT"},
                          {"pointer":"lines[5].currency","message":"must be an ISO 4217 currency code"},
                          {"pointer":"lines[6]","message":"duplicates lines[0] (REV_FREIGHT)"},
                          {"pointer":"bunker","message":"must be left out when lines[7] gives COST_BUNKER"}
                        ]}
                        """, JsonCompareMode.LENIENT))
                .andExpect(jsonPath("$.errors.length()").value(8));

        assertThat(stored()).isEmpty();
    }

    @Test
    void checksTheBunkerConsumption() throws Exception {
        mvc.perform(estimate(voyageId, """
                        {"lines":[],"bunker":{"tons":"-1.00001","fuelGrade":"VLSFO"}}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(content().json("""
                        {"errors":[
                          {"pointer":"bunker.tons","message":"must be zero or greater"},
                          {"pointer":"bunker.tons","message":"must have at most 15 integer digits and 4 decimals"}
                        ]}
                        """, JsonCompareMode.LENIENT));

        mvc.perform(estimate(voyageId, """
                        {"lines":[],"bunker":{"tons":"1","fuelGrade":"DIESEL"}}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("bunker.fuelGrade"));
    }

    @Test
    void checksTheRequestFormat() throws Exception {
        mvc.perform(estimate(voyageId, "{}").with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("lines"));

        mvc.perform(estimate(voyageId, """
                        {"lines":[{"accountCode":"REV_FREIGHT","value":3000000,"currency":"USD"}]}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("lines[0].value"));

        mvc.perform(estimate(voyageId, """
                        {"lines":[{"accountCode":"REV_FREIGHT","currency":"USD"}],"bunker":{"fuelGrade":"VLSFO"}}
                        """).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[*].pointer").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "lines[0].value", "bunker.tons")));
    }

    @Test
    void anUnknownVoyageIsNotFound() throws Exception {
        String body = mvc.perform(estimate(voyageId + 100, EXAMPLE).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putVoyageEstimate", 404);
    }

    private static MockHttpServletRequestBuilder estimate(long voyageId, String body) {
        return put("/api/v1/voyages/{voyageId}/estimate", voyageId).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** {@code account value currency updated_by} per stored line, in account sort order. */
    private List<String> stored() {
        return jdbc.sql("""
                        select a.code || ' ' || l.value || ' ' || coalesce(l.currency, '-') || ' ' || l.updated_by
                        from voyage_estimate_line l join account a on a.id = l.account_id
                        where l.voyage_id = :voyageId
                        order by a.sort_order
                        """)
                .param("voyageId", voyageId)
                .query(String.class)
                .list();
    }
}
