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
 * {@code GET /api/v1/trades} ({@code listTrades}), {@code POST /api/v1/trades} ({@code createTrade}) and
 * {@code PUT /api/v1/trades/{tradeId}/active} ({@code setTradeActive}).
 */
@IntegrationTest
class TradeControllerTests {

    private static final String TRADE = """
            {"code":"KR-EU","name":"Korea - Europe","originRegion":"Far East","destinationRegion":"North Europe","roundVoyageDays":70}
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestClock clock;

    // listTrades

    @Test
    void listTradesRejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/trades")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void listTradesRejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/trades").with(TestJwts.scopes("bpp.plan.write")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listTrades", 403);
    }

    @Test
    void listsTradesOrderedByCode() throws Exception {
        create("""
                {"code":"KR-NA","name":"Korea - North America","originRegion":"Far East","destinationRegion":"North America"}
                """);
        create(TRADE);

        String body = mvc.perform(get("/api/v1/trades").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].code").value("KR-EU"))
                .andExpect(jsonPath("$[0].name").value("Korea - Europe"))
                .andExpect(jsonPath("$[0].originRegion").value("Far East"))
                .andExpect(jsonPath("$[0].destinationRegion").value("North Europe"))
                .andExpect(jsonPath("$[0].roundVoyageDays").value(70))
                .andExpect(jsonPath("$[0].active").value(true))
                .andExpect(jsonPath("$[1].code").value("KR-NA"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(body).get(1).get("roundVoyageDays").isNull())
                .as("an unknown round voyage is null")
                .isTrue();
        OpenApiContract.assertMatchesArrayOf(body, "Trade");
        OpenApiContract.assertMatchesResponse(body, "listTrades", 200);
    }

    // createTrade

    @Test
    void createTradeRejectsARequestWithoutToken() throws Exception {
        mvc.perform(post("/api/v1/trades").contentType(MediaType.APPLICATION_JSON).content(TRADE))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void createTradeRejectsATokenWithoutTheWriteScope() throws Exception {
        mvc.perform(post("/api/v1/trades").with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content(TRADE))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        assertThat(tradeCount()).isZero();
    }

    @Test
    void createsAnActiveTrade() throws Exception {
        String body = mvc.perform(write(post("/api/v1/trades")).content(TRADE))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.code").value("KR-EU"))
                .andExpect(jsonPath("$.roundVoyageDays").value(70))
                .andExpect(jsonPath("$.active").value(true))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatches(TRADE, "TradeInput");
        OpenApiContract.assertMatches(body, "Trade");
        OpenApiContract.assertMatchesResponse(body, "createTrade", 201);
    }

    @Test
    void acceptsAnExplicitNullRoundVoyage() throws Exception {
        mvc.perform(write(post("/api/v1/trades")).content("""
                        {"code":"T1","name":"Trade one","originRegion":"A","destinationRegion":"B","roundVoyageDays":null}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roundVoyageDays").isEmpty());
    }

    @Test
    void rejectsADuplicateCodeAsValidationFailed() throws Exception {
        create(TRADE);

        String body = mvc.perform(write(post("/api/v1/trades")).content(TRADE))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].pointer").value("code"))
                .andExpect(jsonPath("$.errors[0].message").value("A trade with code KR-EU already exists"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "createTrade", 400);
        assertThat(tradeCount()).isOne();
    }

    @Test
    void reportsEveryInvalidFieldAtOnce() throws Exception {
        String body = mvc.perform(write(post("/api/v1/trades")).content("""
                        {"code":"kr-eu","name":"","destinationRegion":"%s","roundVoyageDays":0}
                        """.formatted("x".repeat(41))))
                .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                .andReturn().getResponse().getContentAsString();

        assertThat(pointers(body)).containsExactlyInAnyOrder(
                "code", "name", "originRegion", "destinationRegion", "roundVoyageDays");
        assertThat(tradeCount()).isZero();
    }

    // setTradeActive

    @Test
    void setTradeActiveRejectsARequestWithoutToken() throws Exception {
        long id = createAndGetId(TRADE);

        mvc.perform(put("/api/v1/trades/{id}/active", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(ProblemMatchers.problem(401, "unauthorized"));

        assertThat(state(id)).isEqualTo("true 0");
    }

    @Test
    void setTradeActiveRejectsATokenWithoutTheWriteScope() throws Exception {
        long id = createAndGetId(TRADE);

        String body = mvc.perform(put("/api/v1/trades/{id}/active", id).with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();
        // Authorization comes before the body is read: a malformed body is still 403.
        mvc.perform(put("/api/v1/trades/{id}/active", id).with(TestJwts.scopes("bpp.read"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":\"yes\"}"))
                .andExpect(ProblemMatchers.problem(403, "forbidden"));

        OpenApiContract.assertMatchesResponse(body, "setTradeActive", 403);
        assertThat(state(id)).isEqualTo("true 0");
    }

    @Test
    void deactivatesAndReactivatesATrade() throws Exception {
        long id = createAndGetId(TRADE);
        long other = createAndGetId("""
                {"code":"KR-US","name":"Korea - America","originRegion":"Far East","destinationRegion":"North America","roundVoyageDays":40}
                """);
        Instant created = updatedAt(id);
        clock.advance(Duration.ofHours(1));
        String deactivate = "{\"active\":false}";

        String body = mvc.perform(write(put("/api/v1/trades/{id}/active", id)).content(deactivate))
                .andExpect(status().isNoContent())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).isEmpty();
        OpenApiContract.assertMatches(deactivate, "ActiveInput");
        assertThat(state(id)).isEqualTo("false 1");
        assertThat(updatedAt(id)).isEqualTo(clock.instant()).isAfter(created);
        assertThat(state(other)).isEqualTo("true 0");

        clock.advance(Duration.ofHours(1));
        mvc.perform(write(put("/api/v1/trades/{id}/active", id)).content("{\"active\":true}"))
                .andExpect(status().isNoContent());

        assertThat(state(id)).isEqualTo("true 2");
        assertThat(updatedAt(id)).isEqualTo(clock.instant());
    }

    @Test
    void settingTheSameActiveValueAgainSucceedsAndChangesNothing() throws Exception {
        long id = createAndGetId(TRADE);
        Instant created = updatedAt(id);
        clock.advance(Duration.ofHours(1));

        mvc.perform(write(put("/api/v1/trades/{id}/active", id)).content("{\"active\":true}"))
                .andExpect(status().isNoContent());

        assertThat(state(id)).isEqualTo("true 0");
        assertThat(updatedAt(id)).isEqualTo(created);

        mvc.perform(write(put("/api/v1/trades/{id}/active", id)).content("{\"active\":false}"))
                .andExpect(status().isNoContent());
        Instant deactivated = updatedAt(id);
        clock.advance(Duration.ofHours(1));
        mvc.perform(write(put("/api/v1/trades/{id}/active", id)).content("{\"active\":false}"))
                .andExpect(status().isNoContent());

        assertThat(state(id)).isEqualTo("false 1");
        assertThat(updatedAt(id)).isEqualTo(deactivated);
    }

    @Test
    void setTradeActiveOfAnUnknownTradeIsNotFound() throws Exception {
        long id = createAndGetId(TRADE);

        String body = mvc.perform(write(put("/api/v1/trades/{id}/active", id + 99)).content("{\"active\":false}"))
                .andExpect(ProblemMatchers.problem(404, "not-found"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "setTradeActive", 404);
        assertThat(state(id)).isEqualTo("true 0");
    }

    @Test
    void setTradeActiveRejectsAMissingOrMistypedActive() throws Exception {
        long id = createAndGetId(TRADE);

        for (String content : List.of("{}", "{\"active\":null}", "{\"active\":\"yes\"}", "{\"active\":{}}",
                "{\"active\":[true]}", "{\"active\":1}", "{\"active\":\"false\"}")) {
            String body = mvc.perform(write(put("/api/v1/trades/{id}/active", id)).content(content))
                    .andExpect(ProblemMatchers.problem(400, "validation-failed"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(pointers(body)).as(content).containsExactly("active");
            OpenApiContract.assertMatchesResponse(body, "setTradeActive", 400);
        }
        assertThat(state(id)).isEqualTo("true 0");
    }

    private long createAndGetId(String json) throws Exception {
        String body = mvc.perform(write(post("/api/v1/trades")).content(json))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body).get("id").longValue();
    }

    /** {@code active row_version} of the stored trade. */
    private String state(long id) {
        return jdbc.sql("select active || ' ' || row_version from trade where id = :id").param("id", id)
                .query(String.class).single();
    }

    private Instant updatedAt(long id) {
        return jdbc.sql("select updated_at from trade where id = :id").param("id", id)
                .query(java.sql.Timestamp.class).single().toInstant();
    }

    private void create(String json) throws Exception {
        mvc.perform(write(post("/api/v1/trades")).content(json)).andExpect(status().isCreated());
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request) {
        return request.with(TestJwts.scopes("bpp.masterdata.write")).contentType(MediaType.APPLICATION_JSON);
    }

    private long tradeCount() {
        return jdbc.sql("select count(*) from trade").query(Long.class).single();
    }

    private static List<String> pointers(String body) {
        return JSON.readTree(body).get("errors").valueStream().map(error -> error.get("pointer").stringValue()).toList();
    }
}
