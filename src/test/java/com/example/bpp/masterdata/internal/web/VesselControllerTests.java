package com.example.bpp.masterdata.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestClock;
import com.example.bpp.support.TestJwts;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code GET /api/v1/vessels} ({@code listVessels}), {@code POST /api/v1/vessels} ({@code createVessel}) and
 * {@code PUT /api/v1/vessels/{vesselId}/active} ({@code setVesselActive}).
 */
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

    @Autowired
    TestClock clock;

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

    // setVesselActive

    @Test
    void setVesselActiveRejectsARequestWithoutToken() throws Exception {
        long id = createAndGetId(VESSEL);

        mvc.perform(put("/api/v1/vessels/{id}/active", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));

        assertThat(state(id)).isEqualTo("true 0");
    }

    @Test
    void setVesselActiveRejectsATokenWithoutTheWriteScope() throws Exception {
        long id = createAndGetId(VESSEL);

        String body = mvc.perform(put("/api/v1/vessels/{id}/active", id).with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();
        // Authorization comes before the body is read: a malformed body is still 403.
        mvc.perform(put("/api/v1/vessels/{id}/active", id).with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":\"yes\"}"))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        OpenApiContract.assertMatchesResponse(body, "setVesselActive", 403);
        assertThat(state(id)).isEqualTo("true 0");
    }

    @Test
    void deactivatesAndReactivatesAVessel() throws Exception {
        long id = createAndGetId(VESSEL);
        long other = createAndGetId("""
                {"imoNumber":"9000002","name":"Sample Pioneer","capacityCeu":5000,"ownership":"CHARTERED"}
                """);
        Instant created = updatedAt(id);
        clock.advance(Duration.ofHours(1));
        String deactivate = "{\"active\":false}";

        String body = mvc.perform(write(put("/api/v1/vessels/{id}/active", id)).content(deactivate))
                .andExpect(status().isNoContent())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEmpty();
        OpenApiContract.assertMatches(deactivate, "ActiveInput");
        assertThat(state(id)).isEqualTo("false 1");
        assertThat(updatedAt(id)).isEqualTo(clock.instant()).isAfter(created);
        assertThat(state(other)).isEqualTo("true 0");

        clock.advance(Duration.ofHours(1));
        mvc.perform(write(put("/api/v1/vessels/{id}/active", id)).content("{\"active\":true}"))
                .andExpect(status().isNoContent());

        assertThat(state(id)).isEqualTo("true 2");
        assertThat(updatedAt(id)).isEqualTo(clock.instant());
    }

    @Test
    void settingTheSameActiveValueAgainSucceedsAndChangesNothing() throws Exception {
        long id = createAndGetId(VESSEL);
        Instant created = updatedAt(id);
        clock.advance(Duration.ofHours(1));

        mvc.perform(write(put("/api/v1/vessels/{id}/active", id)).content("{\"active\":true}"))
                .andExpect(status().isNoContent());

        assertThat(state(id)).isEqualTo("true 0");
        assertThat(updatedAt(id)).isEqualTo(created);

        mvc.perform(write(put("/api/v1/vessels/{id}/active", id)).content("{\"active\":false}"))
                .andExpect(status().isNoContent());
        Instant deactivated = updatedAt(id);
        clock.advance(Duration.ofHours(1));
        mvc.perform(write(put("/api/v1/vessels/{id}/active", id)).content("{\"active\":false}"))
                .andExpect(status().isNoContent());

        assertThat(state(id)).isEqualTo("false 1");
        assertThat(updatedAt(id)).isEqualTo(deactivated);
    }

    @Test
    void setVesselActiveOfAnUnknownVesselIsNotFound() throws Exception {
        long id = createAndGetId(VESSEL);

        String body = mvc.perform(write(put("/api/v1/vessels/{id}/active", id + 99)).content("{\"active\":false}"))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "setVesselActive", 404);
        assertThat(state(id)).isEqualTo("true 0");
    }

    @Test
    void setVesselActiveRejectsAMissingOrMistypedActive() throws Exception {
        long id = createAndGetId(VESSEL);

        for (String content : List.of("{}", "{\"active\":null}", "{\"active\":\"yes\"}", "{\"active\":{}}",
                "{\"active\":[true]}", "{\"active\":1}", "{\"active\":\"false\"}")) {
            String body = mvc.perform(write(put("/api/v1/vessels/{id}/active", id)).content(content))
                    .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(pointers(body)).as(content).containsExactly("active");
            OpenApiContract.assertMatchesResponse(body, "setVesselActive", 400);
        }
        assertThat(state(id)).isEqualTo("true 0");
    }

    private long createAndGetId(String json) throws Exception {
        String body = mvc.perform(write(post("/api/v1/vessels")).content(json))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body).get("id").longValue();
    }

    /** {@code active row_version} of the stored vessel. */
    private String state(long id) {
        return jdbc.sql("select active || ' ' || row_version from vessel where id = :id").param("id", id)
                .query(String.class).single();
    }

    private Instant updatedAt(long id) {
        return jdbc.sql("select updated_at from vessel where id = :id").param("id", id)
                .query(java.sql.Timestamp.class).single().toInstant();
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
