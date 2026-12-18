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

/** {@code GET /api/v1/ports} ({@code listPorts}) and {@code POST /api/v1/ports} ({@code createPort}). */
@IntegrationTest
class PortControllerTests {

    private static final String PORT = """
            {"unlocode":"KRPTK","name":"Sample Harbor"}
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    // listPorts

    @Test
    void listPortsRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/ports")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listPortsRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/ports").with(TestJwts.scopes("bpp.masterdata.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listPorts", 403);
    }

    @Test
    void listsPortsOrderedByUnlocode() throws Exception {
        create(PORT);
        create("""
                {"unlocode":"DEBRV","name":"Other Harbor"}
                """);

        String body = mvc.perform(get("/api/v1/ports").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").isNumber())
                .andExpect(jsonPath("$[0].unlocode").value("DEBRV"))
                .andExpect(jsonPath("$[0].name").value("Other Harbor"))
                .andExpect(jsonPath("$[1].unlocode").value("KRPTK"))
                .andExpect(jsonPath("$[1].name").value("Sample Harbor"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesArrayOf(body, "Port");
        OpenApiContract.assertMatchesResponse(body, "listPorts", 200);
    }

    @Test
    void listsNoPortsAsAnEmptyArray() throws Exception {
        mvc.perform(get("/api/v1/ports").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    // createPort

    @Test
    void createPortRejectsARequestWithoutToken() throws Exception {
        mvc.perform(post("/api/v1/ports").contentType(MediaType.APPLICATION_JSON).content(PORT))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));

        assertThat(portCount()).isZero();
    }

    @Test
    void createPortRejectsATokenWithoutTheWriteScope() throws Exception {
        String body = mvc.perform(post("/api/v1/ports").with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content(PORT))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "createPort", 403);
        assertThat(portCount()).isZero();
    }

    @Test
    void createsAPort() throws Exception {
        String body = mvc.perform(write(post("/api/v1/ports")).content(PORT))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.unlocode").value("KRPTK"))
                .andExpect(jsonPath("$.name").value("Sample Harbor"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatches(PORT, "PortInput");
        OpenApiContract.assertMatches(body, "Port");
        OpenApiContract.assertMatchesResponse(body, "createPort", 201);
        long id = JSON.readTree(body).get("id").longValue();
        assertThat(jdbc.sql("select unlocode || ' ' || name from port where id = :id").param("id", id)
                        .query(String.class).single())
                .isEqualTo("KRPTK Sample Harbor");
    }

    @Test
    void acceptsDigitsInTheLocationPartOfTheUnlocode() throws Exception {
        mvc.perform(write(post("/api/v1/ports")).content("""
                        {"unlocode":"KR2AB","name":"Sample Harbor"}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.unlocode").value("KR2AB"));
    }

    @Test
    void rejectsADuplicateUnlocodeAsValidationFailed() throws Exception {
        create(PORT);

        String body = mvc.perform(write(post("/api/v1/ports")).content("""
                        {"unlocode":"KRPTK","name":"Another name"}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].pointer").value("unlocode"))
                .andExpect(jsonPath("$.errors[0].message").value("A port with UN/LOCODE KRPTK already exists"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "createPort", 400);
        assertThat(jdbc.sql("select name from port").query(String.class).list()).containsExactly("Sample Harbor");
    }

    @Test
    void rejectsAMalformedUnlocode() throws Exception {
        for (String unlocode : List.of("krptk", "KRPT", "KRPTKX", "1RPTK", "KR-TK")) {
            String body = mvc.perform(write(post("/api/v1/ports"))
                            .content("{\"unlocode\":\"" + unlocode + "\",\"name\":\"Sample Harbor\"}"))
                    .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(pointers(body)).as(unlocode).containsExactly("unlocode");
            OpenApiContract.assertMatchesResponse(body, "createPort", 400);
        }
        assertThat(portCount()).isZero();
    }

    @Test
    void reportsEveryMissingOrInvalidFieldAtOnce() throws Exception {
        String missing = mvc.perform(write(post("/api/v1/ports")).content("{}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();
        String invalid = mvc.perform(write(post("/api/v1/ports"))
                        .content("{\"unlocode\":\"KR\",\"name\":\"" + "x".repeat(101) + "\"}"))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();
        String blank = mvc.perform(write(post("/api/v1/ports")).content("""
                        {"unlocode":"KRPTK","name":" "}
                        """))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(missing)).containsExactlyInAnyOrder("unlocode", "name");
        assertThat(pointers(invalid)).containsExactlyInAnyOrder("unlocode", "name");
        assertThat(pointers(blank)).containsExactly("name");
        assertThat(portCount()).isZero();
    }

    private void create(String json) throws Exception {
        mvc.perform(write(post("/api/v1/ports")).content(json)).andExpect(status().isCreated());
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.with(TestJwts.scopes("bpp.masterdata.write")).contentType(MediaType.APPLICATION_JSON);
    }

    private long portCount() {
        return jdbc.sql("select count(*) from port").query(Long.class).single();
    }

    private static List<String> pointers(String body) {
        return JSON.readTree(body).get("errors").valueStream().map(error -> error.get("pointer").stringValue()).toList();
    }
}
