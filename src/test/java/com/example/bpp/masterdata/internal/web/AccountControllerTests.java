package com.example.bpp.masterdata.internal.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.OpenApiContract;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** {@code GET /api/v1/accounts} ({@code listAccounts}): the ten fixed accounts, read only. */
@IntegrationTest
class AccountControllerTests {

    @Autowired
    MockMvc mvc;

    @Test
    void rejectsARequestWithoutToken() throws Exception {
        mvc.perform(get("/api/v1/accounts")).andExpect(ProblemMatchers.problem(401, "unauthorized"));
    }

    @Test
    void rejectsATokenWithoutTheReadScope() throws Exception {
        String body = mvc.perform(get("/api/v1/accounts").with(TestJwts.scopes("bpp.close")))
                .andExpect(ProblemMatchers.problem(403, "forbidden"))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesResponse(body, "listAccounts", 403);
    }

    @Test
    void listsTheTenAccountsInSortOrder() throws Exception {
        String body = mvc.perform(get("/api/v1/accounts").with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [
                          {"code":"VOL_CEU","name":"Lifted volume","type":"VOLUME","unit":"CEU","costClass":null,"sortOrder":10},
                          {"code":"CAP_CEU","name":"Deployed capacity","type":"CAPACITY","unit":"CEU","costClass":null,"sortOrder":20},
                          {"code":"DAYS_VOYAGE","name":"Voyage days","type":"DAYS","unit":"DAY","costClass":null,"sortOrder":30},
                          {"code":"REV_FREIGHT","name":"Freight revenue","type":"REVENUE","unit":"MONEY","costClass":null,"sortOrder":40},
                          {"code":"REV_OTHER","name":"Other revenue","type":"REVENUE","unit":"MONEY","costClass":null,"sortOrder":50},
                          {"code":"COST_BUNKER","name":"Bunker cost","type":"COST","unit":"MONEY","costClass":"VOYAGE","sortOrder":60},
                          {"code":"COST_PORT","name":"Port cost","type":"COST","unit":"MONEY","costClass":"VOYAGE","sortOrder":70},
                          {"code":"COST_CANAL","name":"Canal dues","type":"COST","unit":"MONEY","costClass":"VOYAGE","sortOrder":80},
                          {"code":"COST_CARGO","name":"Cargo handling cost","type":"COST","unit":"MONEY","costClass":"VOYAGE","sortOrder":90},
                          {"code":"COST_CHARTER","name":"Charter hire","type":"COST","unit":"MONEY","costClass":"VESSEL","sortOrder":100}
                        ]
                        """, org.springframework.test.json.JsonCompareMode.STRICT))
                .andReturn().getResponse().getContentAsString();

        OpenApiContract.assertMatchesArrayOf(body, "Account");
        OpenApiContract.assertMatchesResponse(body, "listAccounts", 200);
    }

    @Test
    void offersNoWayToChangeAccounts() throws Exception {
        mvc.perform(post("/api/v1/accounts").with(TestJwts.scopes("bpp.masterdata.write"))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(ProblemMatchers.problem(405, "method-not-allowed"));
    }
}
