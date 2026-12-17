package com.example.bpp.planning.internal.web;

import static com.example.bpp.planning.PlanningTestData.amount;
import static com.example.bpp.planning.PlanningTestData.quantity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.planning.PlanningTestData;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** {@code /api/v1/plan-versions/{planVersionId}/lines} ({@code listPlanLines}, {@code putPlanLines}). */
@IntegrationTest
class PlanLineControllerTests {

    private static final String LINES = """
            {
              "lines": [
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "12000" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "CAP_CEU", "value": "15000" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "REV_FREIGHT", "value": "9600000", "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": "400000", "currency": "EUR" }
              ]
            }
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    PlanVersions planVersions;

    PlanningTestData data;
    long version;

    @BeforeEach
    void createDraftVersion() {
        data = new PlanningTestData(trades, fxRateSets, planVersions, jdbc);
        data.trades();
        version = data.draft("FY2027-BUDGET-V1", data.budgetRates());
    }

    // listPlanLines

    @Test
    void listPlanLinesRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/plan-versions/{id}/lines", version)).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listPlanLinesRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listPlanLines", 403);
    }

    @Test
    void listsLinesOrderedByPeriodTradeAndAccountSortOrder() throws Exception {
        data.lines(version,
                amount("2027-02", "KR-EU", "COST_CARGO", "700000000", "KRW"),
                quantity("2027-01", "KR-NA", "VOL_CEU", "8000"),
                amount("2027-01", "KR-EU", "COST_PORT", "400000", "EUR"),
                quantity("2027-01", "KR-EU", "DAYS_VOYAGE", "120.5"),
                quantity("2027-01", "KR-EU", "VOL_CEU", "12000"));

        String body = mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEqualTo("""
                [{"period":"2027-01","tradeCode":"KR-EU","accountCode":"VOL_CEU","value":"12000.00","currency":null},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"DAYS_VOYAGE","value":"120.50","currency":null},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"COST_PORT","value":"400000.00","currency":"EUR"},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"VOL_CEU","value":"8000.00","currency":null},\
                {"period":"2027-02","tradeCode":"KR-EU","accountCode":"COST_CARGO","value":"700000000.00","currency":"KRW"}]""");
        OpenApiContract.assertMatchesArrayOf(body, "Line");
        OpenApiContract.assertMatchesResponse(body, "listPlanLines", 200);
    }

    @Test
    void filtersLinesByPeriodAndTradeCode() throws Exception {
        data.lines(version,
                quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                quantity("2027-01", "KR-NA", "VOL_CEU", "8000"),
                quantity("2027-02", "KR-EU", "VOL_CEU", "11000"));

        mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).param("period", "2027-01")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[*].tradeCode").value(org.hamcrest.Matchers.contains("KR-EU", "KR-NA")));
        mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).param("tradeCode", "KR-EU")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].period").value(org.hamcrest.Matchers.contains("2027-01", "2027-02")));
        mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).param("period", "2027-02").param("tradeCode", "KR-EU")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].value").value("11000.00"));
    }

    @Test
    void listsNoLinesForAnUnknownTradeCode() throws Exception {
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"));

        mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).param("tradeCode", "XX-YY")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().string("[]"));
    }

    @Test
    void listPlanLinesAnswersNotFoundForAnUnknownVersion() throws Exception {
        String body = mvc.perform(get("/api/v1/plan-versions/{id}/lines", 999).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andExpect(jsonPath("$.detail").value("Plan version 999 not found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listPlanLines", 404);
    }

    @Test
    void listPlanLinesRejectsAPeriodThatIsNotAMonth() throws Exception {
        mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).param("period", "2027-13")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("period"));
    }

    // putPlanLines

    @Test
    void putPlanLinesRejectsARequestWithoutToken() throws Exception {
        mvc.perform(put("/api/v1/plan-versions/{id}/lines", version).contentType(MediaType.APPLICATION_JSON).content(LINES))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));

        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    void putPlanLinesRejectsATokenWithoutTheWriteScope() throws Exception {
        String body = mvc.perform(put("/api/v1/plan-versions/{id}/lines", version)
                        .with(TestJwts.scopes("bpp.read", "bpp.plan.confirm"))
                        .contentType(MediaType.APPLICATION_JSON).content(LINES))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putPlanLines", 403);
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    void savesLinesWithoutABodyAndRecordsTheActor() throws Exception {
        mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content(LINES))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        JSON.readTree(LINES).get("lines").forEach(line -> OpenApiContract.assertMatches(line.toString(), "LineInput"));
        assertThat(data.storedLines(version)).containsExactly(
                "2027-01 KR-EU VOL_CEU 12000.0000",
                "2027-01 KR-EU CAP_CEU 15000.0000",
                "2027-01 KR-EU REV_FREIGHT 9600000.0000 USD",
                "2027-01 KR-EU COST_PORT 400000.0000 EUR");
        assertThat(jdbc.sql("select distinct updated_by from plan_line").query(String.class).list()).containsExactly("alice");
    }

    @Test
    void overwritesNamedLinesDeletesNullValuesAndKeepsTheOthers() throws Exception {
        putLines(LINES);

        putLines("""
                {
                  "lines": [
                    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "12500" },
                    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": null, "currency": "EUR" },
                    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_CANAL", "value": null },
                    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "REV_FREIGHT", "value": "9700000", "currency": "EUR" }
                  ]
                }
                """);

        assertThat(data.storedLines(version)).containsExactly(
                "2027-01 KR-EU VOL_CEU 12500.0000",
                "2027-01 KR-EU CAP_CEU 15000.0000",
                "2027-01 KR-EU REV_FREIGHT 9700000.0000 EUR");
    }

    @Test
    @DisplayName("INV-P2 회계연도 밖의 월은 받지 않고 아무것도 저장하지 않는다")
    void rejectsAMonthOutsideTheFiscalYear() throws Exception {
        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "period": "2027-12", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "1" },
                            { "period": "2028-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "1" },
                            { "period": "2026-12", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": null }
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "lines[1].period: must be in fiscal year 2027",
                "lines[2].period: must be in fiscal year 2027");
        OpenApiContract.assertMatchesResponse(body, "putPlanLines", 400);
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    @DisplayName("INV-P3 한 요청에 같은 (월, 항로, 계정)이 두 번 나오면 받지 않는다")
    void rejectsTheSameLineNamedTwice() throws Exception {
        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "1" },
                            { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "VOL_CEU", "value": "2" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": null }
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("lines[2]: duplicates lines[0] (2027-01/KR-EU/VOL_CEU)");
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    @DisplayName("INV-P3 같은 (월, 항로, 계정)을 다시 넣으면 한 줄을 덮어쓴다")
    void keepsOneLinePerKeyWhenWrittenAgain() throws Exception {
        putLines(LINES);
        putLines(LINES);

        assertThat(data.count("plan_line")).isEqualTo(4);
    }

    @Test
    @DisplayName("INV-P4 금액 계정은 통화가 필수이고 수량 계정은 통화가 없어야 한다")
    void enforcesTheCurrencyRuleOfTheAccountUnit() throws Exception {
        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "REV_FREIGHT", "value": "1" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "1", "currency": "USD" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "DAYS_VOYAGE", "value": "1", "currency": "USD" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": "1", "currency": "XYZ" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_CANAL", "value": "1", "currency": "USD" }
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "lines[0].currency: is required for MONEY account REV_FREIGHT",
                "lines[1].currency: must be empty for CEU account VOL_CEU",
                "lines[2].currency: must be empty for DAY account DAYS_VOYAGE",
                "lines[3].currency: must be an ISO 4217 currency code");
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    @DisplayName("INV-P5 음수 계획 값은 받지 않는다")
    void rejectsANegativeValue() throws Exception {
        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "0" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "CAP_CEU", "value": "-1" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": "-0.001", "currency": "USD" }
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "lines[1].value: must be zero or greater",
                "lines[2].value: must be zero or greater");
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    @DisplayName("INV-P2~P5 잘못된 줄이 하나라도 섞이면 아무것도 저장하지 않는다")
    void writesNothingWhenOneLineIsInvalid() throws Exception {
        putLines(LINES);
        List<String> before = data.storedLines(version);

        mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "99" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "CAP_CEU", "value": null },
                            { "period": "2027-02", "tradeCode": "KR-NA", "accountCode": "VOL_CEU", "value": "1" },
                            { "period": "2027-02", "tradeCode": "KR-NA", "accountCode": "CAP_CEU", "value": "-1" }
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].pointer").value("lines[3].value"));

        assertThat(data.count("plan_line")).isEqualTo(4);
        assertThat(data.storedLines(version)).isEqualTo(before);
    }

    @Test
    void reportsEveryInvalidLineWithItsIndex() throws Exception {
        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "period": "2027-01", "tradeCode": "KR-XX", "accountCode": "VOL_CEU", "value": "1" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOLUME", "value": "1" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "CAP_CEU", "value": "1.23456" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "DAYS_VOYAGE", "value": "1234567890123456" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": "1234567890123456", "currency": "USD" }
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly(
                "lines[0].tradeCode: Unknown trade code KR-XX",
                "lines[1].accountCode: Unknown account code VOLUME",
                "lines[2].value: must have at most 15 integer digits and 4 decimals",
                "lines[3].value: must have at most 15 integer digits and 4 decimals",
                "lines[4].value: must have at most 15 integer digits");
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    void keepsAQuantityWithFourDecimalsAndRoundsAnAmountToItsCurrency() throws Exception {
        putLines("""
                {
                  "lines": [
                    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "DAYS_VOYAGE", "value": "120.1234" },
                    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_CARGO", "value": "100.5", "currency": "KRW" },
                    { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": "10.005", "currency": "USD" }
                  ]
                }
                """);

        assertThat(data.storedLines(version)).containsExactly(
                "2027-01 KR-EU DAYS_VOYAGE 120.1234",
                "2027-01 KR-EU COST_PORT 10.0100 USD",
                "2027-01 KR-EU COST_CARGO 101.0000 KRW");
        mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).with(TestJwts.scopes("bpp.read")))
                .andExpect(jsonPath("$[*].value").value(org.hamcrest.Matchers.contains("120.12", "10.01", "101.00")));
    }

    @Test
    void rejectsFormatErrorsOfEveryLine() throws Exception {
        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "1" },
                            { "period": "2027-01", "tradeCode": " ", "accountCode": "", "value": "1" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT", "value": "1", "currency": "usd" },
                            null
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder(
                "lines[0].period", "lines[1].tradeCode", "lines[1].accountCode", "lines[2].currency", "lines[3]");
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    void rejectsALineWithoutTheValueField() throws Exception {
        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        { "lines": [ { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU" } ] }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("lines[0].value: is required");
    }

    @Test
    void rejectsAValueWrittenAsAJsonNumber() throws Exception {
        mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        { "lines": [ { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": 12000 } ] }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("lines[0].value"));
    }

    @Test
    void rejectsAnEmptyRequest() throws Exception {
        mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        { "lines": [] }
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("lines"));
    }

    @Test
    void rejectsMoreLinesThanTheLimit() throws Exception {
        String lines = IntStream.range(0, 5001)
                .mapToObj(i -> """
                        {"period":"2027-01","tradeCode":"KR-EU","accountCode":"VOL_CEU","value":"%d"}""".formatted(i))
                .collect(Collectors.joining(",", "{\"lines\":[", "]}"));

        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content(lines))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(errors(body)).containsExactly("lines: must contain at most 5000 lines");
        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    @DisplayName("INV-P1 확정된 버전의 수치는 바꿀 수 없다")
    void rejectsLineChangesOnAConfirmedVersion() throws Exception {
        putLines(LINES);
        data.confirm(version);

        String body = mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content("""
                        {
                          "lines": [
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU", "value": "1" },
                            { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "CAP_CEU", "value": null }
                          ]
                        }
                        """))
                .andExpect(ProblemMatchers.problem(409, "plan-version-not-draft"))
                .andExpect(jsonPath("$.detail").value(
                        "Plan version FY2027-BUDGET-V1 is CONFIRMED. Copy it to a new version to make changes."))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "putPlanLines", 409);
        assertThat(data.storedLines(version)).containsExactly(
                "2027-01 KR-EU VOL_CEU 12000.0000",
                "2027-01 KR-EU CAP_CEU 15000.0000",
                "2027-01 KR-EU REV_FREIGHT 9600000.0000 USD",
                "2027-01 KR-EU COST_PORT 400000.0000 EUR");
    }

    @Test
    void putPlanLinesAnswersNotFoundForAnUnknownVersion() throws Exception {
        mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", 999)).content(LINES))
                .andExpect(ProblemMatchers.problem(404, "not-found"));

        assertThat(data.count("plan_line")).isZero();
    }

    private void putLines(String json) throws Exception {
        mvc.perform(write(put("/api/v1/plan-versions/{id}/lines", version)).content(json)).andExpect(status().isNoContent());
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.with(TestJwts.user("alice", "bpp.plan.write")).contentType(MediaType.APPLICATION_JSON);
    }

    private static List<String> pointers(String body) {
        return JSON.readTree(body).get("errors").valueStream().map(error -> error.get("pointer").stringValue()).toList();
    }

    private static List<String> errors(String body) {
        return JSON.readTree(body).get("errors").valueStream()
                .map(error -> error.get("pointer").stringValue() + ": " + error.get("message").stringValue())
                .toList();
    }
}
