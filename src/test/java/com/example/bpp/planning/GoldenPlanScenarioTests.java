package com.example.bpp.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.TestJwts;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * The plan of the golden dataset ({@code docs/06-testing.md} section 3) entered and confirmed through
 * the API: its 16 lines in a new version pinned to the golden FX rate set, compared with the lines the
 * fixture itself stores for {@code FY2027-BUDGET-V1}.
 */
@IntegrationTest
class GoldenPlanScenarioTests {

    /** The 16 plan lines of {@code fixtures/golden-2027-01.sql}, as a client sends them. */
    private static final String GOLDEN_LINES = """
            {
              "lines": [
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "VOL_CEU",      "value": "12000" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "CAP_CEU",      "value": "15000" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "DAYS_VOYAGE",  "value": "120" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "REV_FREIGHT",  "value": "9600000",   "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_BUNKER",  "value": "2100000",   "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_PORT",    "value": "400000",    "currency": "EUR" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_CANAL",   "value": "500000",    "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_CARGO",   "value": "700000000", "currency": "KRW" },
                { "period": "2027-01", "tradeCode": "KR-EU", "accountCode": "COST_CHARTER", "value": "2400000",   "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "VOL_CEU",      "value": "8000" },
                { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "CAP_CEU",      "value": "10000" },
                { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "DAYS_VOYAGE",  "value": "90" },
                { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "REV_FREIGHT",  "value": "7200000",   "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "COST_BUNKER",  "value": "1500000",   "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "COST_PORT",    "value": "300000",    "currency": "USD" },
                { "period": "2027-01", "tradeCode": "KR-NA", "accountCode": "COST_CHARTER", "value": "1800000",   "currency": "USD" }
              ]
            }
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    long goldenRates;
    long goldenVersion;

    @BeforeEach
    void loadGoldenData() {
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/golden-2027-01.sql")).execute(dataSource);
        goldenRates = jdbc.sql("select id from fx_rate_set where code = 'FY2027-BUDGET'").query(Long.class).single();
        goldenVersion = jdbc.sql("select id from plan_version where code = 'FY2027-BUDGET-V1'").query(Long.class).single();
    }

    @Test
    void entersTheGoldenPlanThroughTheApiAndConfirmsIt() throws Exception {
        String created = mvc.perform(post("/api/v1/plan-versions").with(TestJwts.user("planner", "bpp.plan.write"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"FY2027-BUDGET-V2","type":"BUDGET","fiscalYear":2027,"fxRateSetId":%d}
                                """.formatted(goldenRates)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long version = JSON.readTree(created).get("id").longValue();

        mvc.perform(put("/api/v1/plan-versions/{id}/lines", version).with(TestJwts.user("planner", "bpp.plan.write"))
                        .contentType(MediaType.APPLICATION_JSON).content(GOLDEN_LINES))
                .andExpect(status().isNoContent());

        assertThat(storedLines(version)).hasSize(16).isEqualTo(storedLines(goldenVersion));

        String lines = mvc.perform(get("/api/v1/plan-versions/{id}/lines", version).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(lines).isEqualTo("""
                [{"period":"2027-01","tradeCode":"KR-EU","accountCode":"VOL_CEU","value":"12000.00","currency":null},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"CAP_CEU","value":"15000.00","currency":null},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"DAYS_VOYAGE","value":"120.00","currency":null},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"REV_FREIGHT","value":"9600000.00","currency":"USD"},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"COST_BUNKER","value":"2100000.00","currency":"USD"},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"COST_PORT","value":"400000.00","currency":"EUR"},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"COST_CANAL","value":"500000.00","currency":"USD"},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"COST_CARGO","value":"700000000.00","currency":"KRW"},\
                {"period":"2027-01","tradeCode":"KR-EU","accountCode":"COST_CHARTER","value":"2400000.00","currency":"USD"},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"VOL_CEU","value":"8000.00","currency":null},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"CAP_CEU","value":"10000.00","currency":null},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"DAYS_VOYAGE","value":"90.00","currency":null},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"REV_FREIGHT","value":"7200000.00","currency":"USD"},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"COST_BUNKER","value":"1500000.00","currency":"USD"},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"COST_PORT","value":"300000.00","currency":"USD"},\
                {"period":"2027-01","tradeCode":"KR-NA","accountCode":"COST_CHARTER","value":"1800000.00","currency":"USD"}]""");
        OpenApiContract.assertMatchesResponse(lines, "listPlanLines", 200);

        String confirmed = mvc.perform(post("/api/v1/plan-versions/{id}/confirm", version)
                        .with(TestJwts.user("controller", "bpp.plan.confirm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.confirmedBy").value("controller"))
                .andExpect(jsonPath("$.fxRateSetId").value(goldenRates))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(confirmed, "confirmPlanVersion", 200);

        assertThat(jdbc.sql("select locked from fx_rate_set where id = :id").param("id", goldenRates)
                        .query(Boolean.class).single())
                .isTrue();
        assertThat(storedLines(version)).isEqualTo(storedLines(goldenVersion));
        assertThat(jdbc.sql("select action from audit_log").query(String.class).list())
                .containsExactly("PLAN_VERSION_CONFIRMED");
    }

    @Test
    void confirmsTheGoldenVersionItself() throws Exception {
        mvc.perform(post("/api/v1/plan-versions/{id}/confirm", goldenVersion).with(TestJwts.scopes("bpp.plan.confirm")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("FY2027-BUDGET-V1"))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        mvc.perform(get("/api/v1/plan-versions/{id}/lines", goldenVersion).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(16));
    }

    /** {@code trade account value currency} per line, ordered by trade and account sort order. */
    private List<String> storedLines(long planVersionId) {
        return jdbc.sql("""
                        select to_char(l.period, 'YYYY-MM') || ' ' || t.code || ' ' || a.code || ' '
                               || l.value || coalesce(' ' || l.currency, '') as line
                        from plan_line l
                        join trade t on t.id = l.trade_id
                        join account a on a.id = l.account_id
                        where l.plan_version_id = :id
                        order by l.period, t.code, a.sort_order
                        """)
                .param("id", planVersionId)
                .query(String.class)
                .list();
    }
}
