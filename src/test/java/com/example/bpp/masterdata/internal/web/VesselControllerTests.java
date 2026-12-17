package com.example.bpp.masterdata.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

/** {@code GET /api/v1/vessels} ({@code listVessels}) and {@code POST /api/v1/vessels} ({@code createVessel}). */
@IntegrationTest
class VesselControllerTests {

    private static final String VESSEL = """
            {"imoNumber":"9000001","name":"Sample Leader","capacityCeu":6500,"ownership":"OWNED"}
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    // listVessels

    @Test
    void listVesselsRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/vessels")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listVesselsRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/vessels").with(TestJwts.scopes("bpp.masterdata.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listVessels", 403);
    }

    @Test
    void listsVesselsOrderedByImoNumber() throws Exception {
        create("""
                {"imoNumber":"9000002","name":"Sample Pioneer","capacityCeu":5000,"ownership":"CHARTERED"}
                """);
        create(VESSEL);

        String body = mvc.perform(get("/api/v1/vessels").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].imoNumber").value("9000001"))
                .andExpect(jsonPath("$[0].name").value("Sample Leader"))
                .andExpect(jsonPath("$[0].capacityCeu").value(6500))
                .andExpect(jsonPath("$[0].ownership").value("OWNED"))
                .andExpect(jsonPath("$[0].active").value(true))
                .andExpect(jsonPath("$[1].imoNumber").value("9000002"))
                .andExpect(jsonPath("$[1].ownership").value("CHARTERED"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesArrayOf(body, "Vessel");
        OpenApiContract.assertMatchesResponse(body, "listVessels", 200);
    }

    @Test
    void listsNoVesselsAsAnEmptyArray() throws Exception {
        mvc.perform(get("/api/v1/vessels").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    // createVessel

    @Test
    void createVesselRejectsARequestWithoutToken() throws Exception {
        mvc.perform(post("/api/v1/vessels").contentType(MediaType.APPLICATION_JSON).content(VESSEL))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void createVesselRejectsATokenWithoutTheWriteScope() throws Exception {
        mvc.perform(post("/api/v1/vessels").with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content(VESSEL))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        assertThat(vesselCount()).isZero();
    }

    @Test
    void createsAnActiveVessel() throws Exception {
        String body = mvc.perform(write(post("/api/v1/vessels")).content(VESSEL))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.imoNumber").value("9000001"))
                .andExpect(jsonPath("$.name").value("Sample Leader"))
                .andExpect(jsonPath("$.capacityCeu").value(6500))
                .andExpect(jsonPath("$.ownership").value("OWNED"))
                .andExpect(jsonPath("$.active").value(true))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatches(VESSEL, "VesselInput");
        OpenApiContract.assertMatches(body, "Vessel");
        OpenApiContract.assertMatchesResponse(body, "createVessel", 201);
        assertThat(jdbc.sql("select created_at = :now and updated_at = :now from vessel")
                        .param("now", java.time.OffsetDateTime.parse("2027-02-03T01:00:00Z"))
                        .query(Boolean.class).single())
                .as("timestamps come from the application clock")
                .isTrue();
    }

    @Test
    void rejectsADuplicateImoNumberAsValidationFailed() throws Exception {
        create(VESSEL);

        String body = mvc.perform(write(post("/api/v1/vessels")).content("""
                        {"imoNumber":"9000001","name":"Another name","capacityCeu":4000,"ownership":"CHARTERED"}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].pointer").value("imoNumber"))
                .andExpect(jsonPath("$.errors[0].message").value("A vessel with IMO number 9000001 already exists"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "createVessel", 400);
        assertThat(vesselCount()).isOne();
    }

    @Test
    void reportsEveryInvalidFieldAtOnce() throws Exception {
        String body = mvc.perform(write(post("/api/v1/vessels")).content("""
                        {"imoNumber":"90001","name":" ","capacityCeu":0}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder("imoNumber", "name", "capacityCeu", "ownership");
        assertThat(vesselCount()).isZero();
    }

    @Test
    void rejectsAnUnknownOwnership() throws Exception {
        mvc.perform(write(post("/api/v1/vessels")).content("""
                        {"imoNumber":"9000001","name":"Sample Leader","capacityCeu":6500,"ownership":"LEASED"}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors[0].pointer").value("ownership"));
    }

    private void create(String json) throws Exception {
        mvc.perform(write(post("/api/v1/vessels")).content(json)).andExpect(status().isCreated());
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.with(TestJwts.scopes("bpp.masterdata.write")).contentType(MediaType.APPLICATION_JSON);
    }

    private long vesselCount() {
        return jdbc.sql("select count(*) from vessel").query(Long.class).single();
    }

    private static List<String> pointers(String body) {
        return JSON.readTree(body).get("errors").valueStream().map(error -> error.get("pointer").stringValue()).toList();
    }
}
