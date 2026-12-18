package com.example.bpp.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.TestJwts;
import java.util.List;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The golden dataset through {@code getVariance} and {@code getKpis}: every expected value of
 * {@code docs/06-testing.md} section 3, compared as JSON strings.
 */
@IntegrationTest
class GoldenPerformanceScenarioTests {

    /** {@code docs/06-testing.md} section 3, variance table: trade, account, plan, actual, variance, percentage. */
    private static final List<String> GOLDEN_VARIANCE = List.of(
            "KR-EU VOL_CEU 12000.00 11400.00 -600.00 -5.00",
            "KR-EU CAP_CEU 15000.00 15000.00 0.00 0.00",
            "KR-EU DAYS_VOYAGE 120.00 124.00 4.00 3.33",
            "KR-EU REV_FREIGHT 9600000.00 9348000.00 -252000.00 -2.63",
            "KR-EU COST_BUNKER 2100000.00 2250000.00 150000.00 7.14",
            "KR-EU COST_PORT 440000.00 451000.00 11000.00 2.50",
            "KR-EU COST_CANAL 500000.00 500000.00 0.00 0.00",
            "KR-EU COST_CARGO 490000.00 476000.00 -14000.00 -2.86",
            "KR-EU COST_CHARTER 2400000.00 2400000.00 0.00 0.00",
            "KR-NA VOL_CEU 8000.00 8400.00 400.00 5.00",
            "KR-NA CAP_CEU 10000.00 10000.00 0.00 0.00",
            "KR-NA DAYS_VOYAGE 90.00 88.00 -2.00 -2.22",
            "KR-NA REV_FREIGHT 7200000.00 7476000.00 276000.00 3.83",
            "KR-NA COST_BUNKER 1500000.00 1560000.00 60000.00 4.00",
            "KR-NA COST_PORT 300000.00 310000.00 10000.00 3.33",
            "KR-NA COST_CANAL 0.00 120000.00 120000.00 null",
            "KR-NA COST_CHARTER 1800000.00 1800000.00 0.00 0.00");

    /** {@code docs/06-testing.md} section 3, KPI table: KPI, then plan and actual per scope. */
    private static final List<String> GOLDEN_KPIS_ALL = List.of(
            "UTILIZATION 0.8000 0.7920",
            "NET_FREIGHT_PER_CEU 840.00 849.70",
            "OPERATING_RESULT 7270000.00 6957000.00",
            "RESULT_PER_DAY 34619.05 32816.04",
            "TCE_PER_DAY 54619.05 52627.36",
            "BUNKER_COST_PER_CEU 180.00 192.42");

    private static final List<String> GOLDEN_KPIS_EU = List.of(
            "UTILIZATION 0.8000 0.7600",
            "NET_FREIGHT_PER_CEU 800.00 820.00",
            "OPERATING_RESULT 3670000.00 3271000.00",
            "RESULT_PER_DAY 30583.33 26379.03",
            "TCE_PER_DAY 50583.33 45733.87",
            "BUNKER_COST_PER_CEU 175.00 197.37");

    private static final List<String> GOLDEN_KPIS_NA = List.of(
            "UTILIZATION 0.8000 0.8400",
            "NET_FREIGHT_PER_CEU 900.00 890.00",
            "OPERATING_RESULT 3600000.00 3686000.00",
            "RESULT_PER_DAY 40000.00 41886.36",
            "TCE_PER_DAY 60000.00 62340.91",
            "BUNKER_COST_PER_CEU 187.50 185.71");

    private static final JsonMapper JSON = JsonMapper.builder().build();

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

    @Test
    void theVarianceOfTheGoldenDataIsTheDocumentedOneInOrder() throws Exception {
        String body = variance("2027-01", "2027-01", null);

        assertThat(body).isEqualTo(varianceJson(GOLDEN_VARIANCE));
        OpenApiContract.assertMatchesResponse(body, "getVariance", 200);
    }

    @Test
    void theTradeFilterGivesTheRowsOfThatTrade() throws Exception {
        assertThat(variance("2027-01", "2027-01", "KR-EU")).isEqualTo(varianceJson(GOLDEN_VARIANCE.subList(0, 9)));
        assertThat(variance("2027-01", "2027-01", "KR-NA")).isEqualTo(varianceJson(GOLDEN_VARIANCE.subList(9, 17)));
    }

    @Test
    void sumsSeveralActualLinesOfTheSameTradeAndAccount() throws Exception {
        assertThat(jdbc.sql("""
                        select count(*) from actual_line l join trade t on t.id = l.trade_id
                        join account a on a.id = l.account_id where t.code = 'KR-EU' and a.code = 'VOL_CEU'
                        """).query(Long.class).single()).isEqualTo(2);

        JsonNode row = row(variance("2027-01", "2027-01", "KR-EU"), "VOL_CEU");

        // 5900 + 5500
        assertThat(row.get("actualValue").stringValue()).isEqualTo("11400.00");
    }

    @Test
    void convertsEachLineToUsdBeforeSumming() throws Exception {
        // Golden: 340,000,123 KRW -> 238,000.09 and 339,999,877 KRW -> 237,999.91.
        assertThat(row(variance("2027-01", "2027-01", "KR-EU"), "COST_CARGO").get("actualValue").stringValue())
                .isEqualTo("476000.00");

        // docs/02 section 1: three lines of 1,000,007 KRW at 0.0007 are 2,100.00, not 2,100.01.
        long rates = data.fxRateSetOf(version);
        data.rate(rates, "2027-02", "KRW", "0.0007");
        data.actualLine("krw-1", "2027-02", "KR-EU", "COST_CARGO", "1000007", "KRW", null);
        data.actualLine("krw-2", "2027-02", "KR-EU", "COST_CARGO", "1000007", "KRW", null);
        data.actualLine("krw-3", "2027-02", "KR-EU", "COST_CARGO", "1000007", "KRW", null);

        assertThat(variance("2027-02", "2027-02", null)).isEqualTo("""
                [{"period":"2027-02","tradeCode":"KR-EU","accountCode":"COST_CARGO","planValue":"0.00",\
                "actualValue":"2100.00","variance":"2100.00","variancePct":null}]""");
    }

    @Test
    void anAccountWithoutPlanHasZeroPlanAndNoPercentage() throws Exception {
        JsonNode row = row(variance("2027-01", "2027-01", "KR-NA"), "COST_CANAL");

        assertThat(row.get("planValue").stringValue()).isEqualTo("0.00");
        assertThat(row.get("actualValue").stringValue()).isEqualTo("120000.00");
        assertThat(row.get("variancePct").isNull()).isTrue();
    }

    @Test
    void roundsANegativePercentageHalfUpAwayFromZero() throws Exception {
        // (9,348,000 - 9,600,000) / 9,600,000 * 100 = -2.625
        assertThat(row(variance("2027-01", "2027-01", "KR-EU"), "REV_FREIGHT").get("variancePct").stringValue())
                .isEqualTo("-2.63");
    }

    @Test
    @DisplayName("INV-K2 골든 데이터의 지표 18개가 문서 값과 같고 전체는 계정 합계에서 다시 계산한 값이다")
    void theKpisOfTheGoldenDataAreTheDocumentedOnes() throws Exception {
        String all = kpis(null);
        String eu = kpis("KR-EU");
        String na = kpis("KR-NA");

        assertThat(all).isEqualTo(kpiJson(null, GOLDEN_KPIS_ALL));
        assertThat(eu).isEqualTo(kpiJson("KR-EU", GOLDEN_KPIS_EU));
        assertThat(na).isEqualTo(kpiJson("KR-NA", GOLDEN_KPIS_NA));
        OpenApiContract.assertMatchesResponse(all, "getKpis", 200);
        OpenApiContract.assertMatchesResponse(eu, "getKpis", 200);
    }

    @Test
    void theDocumentedExamplesOfTheApiDocumentHold() throws Exception {
        String variance = variance("2027-01", "2027-01", "KR-EU");
        assertThat(variance).contains("""
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"VOL_CEU",\
                "planValue":"12000.00","actualValue":"11400.00","variance":"-600.00","variancePct":"-5.00"}""");
        assertThat(variance).contains("""
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"COST_PORT",\
                "planValue":"440000.00","actualValue":"451000.00","variance":"11000.00","variancePct":"2.50"}""");

        String kpis = kpis(null);
        assertThat(kpis).contains("""
                {"period":"2027-01","tradeCode":null,"kpiCode":"UTILIZATION","planValue":"0.8000","actualValue":"0.7920"}""");
        assertThat(kpis).contains("""
                {"period":"2027-01","tradeCode":null,"kpiCode":"TCE_PER_DAY","planValue":"54619.05","actualValue":"52627.36"}""");
    }

    private String variance(String from, String to, String tradeCode) throws Exception {
        var request = get("/api/v1/performance/variance")
                .param("planVersionId", Long.toString(version))
                .param("from", from)
                .param("to", to)
                .with(TestJwts.scopes("bpp.read"));
        if (tradeCode != null) {
            request = request.param("tradeCode", tradeCode);
        }
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private String kpis(String tradeCode) throws Exception {
        var request = get("/api/v1/performance/kpis")
                .param("planVersionId", Long.toString(version))
                .param("from", "2027-01")
                .param("to", "2027-01")
                .with(TestJwts.scopes("bpp.read"));
        if (tradeCode != null) {
            request = request.param("tradeCode", tradeCode);
        }
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static JsonNode row(String body, String accountCode) {
        for (JsonNode row : JSON.readTree(body)) {
            if (row.get("accountCode").stringValue().equals(accountCode)) {
                return row;
            }
        }
        throw new AssertionError("No row for " + accountCode + " in " + body);
    }

    private static String varianceJson(List<String> rows) {
        return rows.stream().map(row -> {
            String[] f = row.split(" ");
            return "{\"period\":\"2027-01\",\"tradeCode\":\"" + f[0] + "\",\"accountCode\":\"" + f[1]
                    + "\",\"planValue\":\"" + f[2] + "\",\"actualValue\":\"" + f[3] + "\",\"variance\":\"" + f[4]
                    + "\",\"variancePct\":" + (f[5].equals("null") ? "null" : "\"" + f[5] + "\"") + "}";
        }).collect(Collectors.joining(",", "[", "]"));
    }

    private static String kpiJson(String tradeCode, List<String> rows) {
        String trade = tradeCode == null ? "null" : "\"" + tradeCode + "\"";
        return rows.stream().map(row -> {
            String[] f = row.split(" ");
            return "{\"period\":\"2027-01\",\"tradeCode\":" + trade + ",\"kpiCode\":\"" + f[0]
                    + "\",\"planValue\":\"" + f[1] + "\",\"actualValue\":\"" + f[2] + "\"}";
        }).collect(Collectors.joining(",", "[", "]"));
    }
}
