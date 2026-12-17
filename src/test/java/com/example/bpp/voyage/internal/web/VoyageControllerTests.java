package com.example.bpp.voyage.internal.web;

import static com.example.bpp.voyage.VoyageTestData.OPS;
import static com.example.bpp.voyage.VoyageTestData.T1;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import com.example.bpp.voyage.VoyageIngestion;
import com.example.bpp.voyage.VoyageTestData;
import com.example.bpp.voyage.Voyages;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

/** {@code /api/v1/voyages} ({@code listVoyages}) and {@code /api/v1/voyages/{voyageId}} ({@code getVoyage}). */
@IntegrationTest
class VoyageControllerTests {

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
    JdbcClient jdbc;

    @BeforeEach
    void voyages() {
        new VoyageTestData(vessels, trades, jdbc).masterData();
        ingestion.ingest(OPS, VoyageTestData.record("V-1", "EU2701A", T1));
        ingestion.ingest(OPS, VoyageTestData.record("V-2", "NA2701A", "KR-NA", "2027-01-10", "2027-01-30"));
        ingestion.ingest(OPS, VoyageTestData.record("V-3", "EU2702A", "KR-EU", "2027-02-01", "2027-03-03"));
        ingestion.ingest(OPS, VoyageTestData.record("V-4", "NA2612A", "KR-NA", "2026-12-20", "2027-01-08"));
        // The same departure date as V-3: the later id comes first.
        ingestion.ingest(OPS, VoyageTestData.record("V-5", "EU2702B", "KR-EU", "2027-02-01", "2027-03-05"));
    }

    // listVoyages

    @Test
    void listVoyagesRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/voyages")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listVoyagesRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/voyages").with(TestJwts.scopes("bpp.integration")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listVoyages", 403);
    }

    @Test
    void listsVoyagesByDepartureNewestFirst() throws Exception {
        long eu2701a = id("EU2701A");
        String body = mvc.perform(get("/api/v1/voyages").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].voyageNo").value(Matchers.contains(
                        "EU2702B", "EU2702A", "NA2701A", "EU2701A", "NA2612A")))
                .andExpect(content().json("""
                        {"page":0,"size":50,"totalItems":5}
                        """, JsonCompareMode.LENIENT))
                .andExpect(jsonPath("$.items[3]").value(Matchers.equalTo(java.util.Map.of(
                        "id", (int) eu2701a, "voyageNo", "EU2701A", "vesselImoNumber", "9000001",
                        "tradeCode", "KR-EU", "loadPort", "KRPTK", "dischargePort", "DEBRV",
                        "departureDate", "2027-01-06", "arrivalDate", "2027-02-05", "status", "SAILING"))))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listVoyages", 200);
    }

    @Test
    void writesMissingPortsAsNull() throws Exception {
        mvc.perform(get("/api/v1/voyages").param("tradeCode", "KR-NA").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[
                          {"voyageNo":"NA2701A","vesselImoNumber":"9000002","tradeCode":"KR-NA","loadPort":null,
                           "dischargePort":null,"departureDate":"2027-01-10","arrivalDate":"2027-01-30","status":"PLANNED"},
                          {"voyageNo":"NA2612A"}
                        ],"page":0,"size":50,"totalItems":2}
                        """, JsonCompareMode.LENIENT));
    }

    @Test
    void filtersByTradeAndDepartureDatesInclusive() throws Exception {
        mvc.perform(get("/api/v1/voyages")
                        .param("tradeCode", "KR-EU")
                        .param("departureFrom", "2027-01-06")
                        .param("departureTo", "2027-02-01")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].voyageNo").value(Matchers.contains("EU2702B", "EU2702A", "EU2701A")))
                .andExpect(jsonPath("$.totalItems").value(3));

        mvc.perform(get("/api/v1/voyages")
                        .param("departureFrom", "2027-01-07")
                        .param("departureTo", "2027-01-31")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].voyageNo").value(Matchers.contains("NA2701A")));
    }

    @Test
    void anUnknownTradeOrAnEmptyDateRangeGivesAnEmptyPage() throws Exception {
        mvc.perform(get("/api/v1/voyages").param("tradeCode", "KR-XX").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[],"page":0,"size":50,"totalItems":0}
                        """, JsonCompareMode.STRICT));

        mvc.perform(get("/api/v1/voyages")
                        .param("departureFrom", "2027-02-01")
                        .param("departureTo", "2027-01-01")
                        .with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void pagesThroughTheVoyages() throws Exception {
        mvc.perform(get("/api/v1/voyages").param("page", "0").param("size", "2").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].voyageNo").value(Matchers.contains("EU2702B", "EU2702A")))
                .andExpect(content().json("""
                        {"page":0,"size":2,"totalItems":5}
                        """, JsonCompareMode.LENIENT));
        mvc.perform(get("/api/v1/voyages").param("page", "1").param("size", "2").with(TestJwts.scopes("bpp.read")))
                .andExpect(jsonPath("$.items[*].voyageNo").value(Matchers.contains("NA2701A", "EU2701A")));
        mvc.perform(get("/api/v1/voyages").param("page", "2").param("size", "2").with(TestJwts.scopes("bpp.read")))
                .andExpect(jsonPath("$.items[*].voyageNo").value(Matchers.contains("NA2612A")));
        mvc.perform(get("/api/v1/voyages").param("page", "3").param("size", "2").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[],"page":3,"size":2,"totalItems":5}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    void rejectsAPageOrSizeOutOfRange() throws Exception {
        String body = mvc.perform(get("/api/v1/voyages").param("size", "201").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("size"))
                .andReturn().getResponse().getContentAsString();
        OpenApiContract.assertMatchesResponse(body, "listVoyages", 400);

        mvc.perform(get("/api/v1/voyages").param("size", "0").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("size"));
        mvc.perform(get("/api/v1/voyages").param("page", "-1").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("page"));
    }

    @Test
    void rejectsADepartureThatIsNotADate() throws Exception {
        mvc.perform(get("/api/v1/voyages").param("departureFrom", "2027-13-01").with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("departureFrom"));
    }

    // getVoyage

    @Test
    void getVoyageRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/voyages/{id}", id("EU2701A"))).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void getVoyageRejectsATokenWithoutTheReadScope() throws Exception {
        mvc.perform(get("/api/v1/voyages/{id}", id("EU2701A")).with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));
    }

    @Test
    void getsAVoyage() throws Exception {
        long id = id("EU2701A");
        String body = mvc.perform(get("/api/v1/voyages/{id}", id).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"id":%d,"voyageNo":"EU2701A","vesselImoNumber":"9000001","tradeCode":"KR-EU",
                         "loadPort":"KRPTK","dischargePort":"DEBRV","departureDate":"2027-01-06",
                         "arrivalDate":"2027-02-05","status":"SAILING"}
                        """.formatted(id), JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatches(body, "Voyage");
        OpenApiContract.assertMatchesResponse(body, "getVoyage", 200);
    }

    @Test
    void getVoyageAnswersNotFoundForAnUnknownId() throws Exception {
        String body = mvc.perform(get("/api/v1/voyages/{id}", 999_999).with(TestJwts.scopes("bpp.read")))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "getVoyage", 404);
    }

    private long id(String voyageNo) {
        return voyages.findByVoyageNo(voyageNo).orElseThrow().id();
    }
}
