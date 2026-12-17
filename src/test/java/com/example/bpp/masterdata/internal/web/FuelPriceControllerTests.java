package com.example.bpp.masterdata.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** {@code GET /api/v1/fuel-prices} ({@code listFuelPrices}) and {@code PUT /api/v1/fuel-prices} ({@code putFuelPrices}). */
@IntegrationTest
class FuelPriceControllerTests {

    private static final String PRICES = """
            [
              {"period":"2027-01","fuelGrade":"VLSFO","priceUsdPerTon":"620"},
              {"period":"2027-01","fuelGrade":"HFO","priceUsdPerTon":"480.5"},
              {"period":"2027-02","fuelGrade":"LNG","priceUsdPerTon":"700.25"}
            ]
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    // listFuelPrices

    @Test
    void listFuelPricesRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/fuel-prices")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listFuelPricesRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/fuel-prices").with(TestJwts.scopes("bpp.masterdata.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listFuelPrices", 403);
    }

    @Test
    void listsAllPricesOrderedByPeriodAndGradeWithTwoDecimals() throws Exception {
        putPrices(PRICES);

        String body = mvc.perform(get("/api/v1/fuel-prices").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo("""
                [{"period":"2027-01","fuelGrade":"HFO","priceUsdPerTon":"480.50"},\
                {"period":"2027-01","fuelGrade":"VLSFO","priceUsdPerTon":"620.00"},\
                {"period":"2027-02","fuelGrade":"LNG","priceUsdPerTon":"700.25"}]""");
        OpenApiContract.assertMatchesArrayOf(body, "FuelPrice");
        OpenApiContract.assertMatchesResponse(body, "listFuelPrices", 200);
    }

    @Test
    void listsThePricesOfOneMonth() throws Exception {
        putPrices(PRICES);

        mvc.perform(get("/api/v1/fuel-prices").param("period", "2027-02").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].fuelGrade").value("LNG"));
        mvc.perform(get("/api/v1/fuel-prices").param("period", "2027-03").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().string("[]"));
    }

    @Test
    void rejectsAMalformedPeriodFilter() throws Exception {
        String body = mvc.perform(get("/api/v1/fuel-prices").param("period", "2027-13").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("period"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listFuelPrices", 400);
    }

    // putFuelPrices

    @Test
    void putFuelPricesRejectsARequestWithoutToken() throws Exception {
        mvc.perform(put("/api/v1/fuel-prices").contentType(MediaType.APPLICATION_JSON).content(PRICES))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void putFuelPricesRejectsATokenWithoutTheWriteScope() throws Exception {
        mvc.perform(put("/api/v1/fuel-prices").with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content(PRICES))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        assertThat(count()).isZero();
    }

    @Test
    void savesPricesWithoutABody() throws Exception {
        mvc.perform(write(put("/api/v1/fuel-prices")).content(PRICES))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        OpenApiContract.assertMatchesArrayOf(PRICES, "FuelPrice");
        assertThat(prices()).containsExactly("2027-01 HFO 480.50", "2027-01 VLSFO 620.00", "2027-02 LNG 700.25");
    }

    @Test
    void overwritesNamedPricesAndKeepsTheOthers() throws Exception {
        putPrices(PRICES);

        putPrices("""
                [
                  {"period":"2027-01","fuelGrade":"HFO","priceUsdPerTon":"490"},
                  {"period":"2027-01","fuelGrade":"MGO","priceUsdPerTon":"850.10"}
                ]
                """);

        assertThat(prices()).containsExactly(
                "2027-01 HFO 490.00", "2027-01 MGO 850.10", "2027-01 VLSFO 620.00", "2027-02 LNG 700.25");
    }

    @Test
    void reportsEveryInvalidPriceWithItsIndexAndSavesNothing() throws Exception {
        String body = mvc.perform(write(put("/api/v1/fuel-prices")).content("""
                        [
                          {"period":"2027-01","fuelGrade":"HFO","priceUsdPerTon":"480"},
                          {"period":"2027-01","fuelGrade":"VLSFO","priceUsdPerTon":"620.505"},
                          {"period":"2027-01","priceUsdPerTon":"0"}
                        ]
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder(
                "[1].priceUsdPerTon", "[2].fuelGrade", "[2].priceUsdPerTon");
        OpenApiContract.assertMatchesResponse(body, "putFuelPrices", 400);
        assertThat(count()).isZero();
    }

    @Test
    void rejectsAnUnknownGrade() throws Exception {
        mvc.perform(write(put("/api/v1/fuel-prices")).content("""
                        [{"period":"2027-01","fuelGrade":"DIESEL","priceUsdPerTon":"1"}]
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("[0].fuelGrade"));
    }

    @Test
    void rejectsTheSamePriceNamedTwice() throws Exception {
        mvc.perform(write(put("/api/v1/fuel-prices")).content("""
                        [
                          {"period":"2027-01","fuelGrade":"HFO","priceUsdPerTon":"480"},
                          {"period":"2027-01","fuelGrade":"HFO","priceUsdPerTon":"490"}
                        ]
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].pointer").value("[1]"))
                .andExpect(jsonPath("$.errors[0].message").value("duplicates [0] (2027-01 HFO)"));

        assertThat(count()).isZero();
    }

    @Test
    void rejectsAnEmptyList() throws Exception {
        mvc.perform(write(put("/api/v1/fuel-prices")).content("[]"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("$"));
    }

    private void putPrices(String json) throws Exception {
        mvc.perform(write(put("/api/v1/fuel-prices")).content(json)).andExpect(status().isNoContent());
    }

    private List<String> prices() {
        return jdbc.sql("""
                        select to_char(period, 'YYYY-MM') || ' ' || fuel_grade || ' ' || price_usd_per_ton from fuel_price
                        order by period, fuel_grade
                        """)
                .query(String.class)
                .list();
    }

    private long count() {
        return jdbc.sql("select count(*) from fuel_price").query(Long.class).single();
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.with(TestJwts.scopes("bpp.masterdata.write")).contentType(MediaType.APPLICATION_JSON);
    }

    private static List<String> pointers(String body) {
        return JSON.readTree(body).get("errors").valueStream().map(error -> error.get("pointer").stringValue()).toList();
    }
}
