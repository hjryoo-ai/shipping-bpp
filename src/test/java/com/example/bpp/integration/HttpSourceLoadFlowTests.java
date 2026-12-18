package com.example.bpp.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.support.DefaultProfileTest;
import com.example.bpp.support.FakeExternalSystems;
import com.example.bpp.support.FakeExternalSystems.Reply;
import com.example.bpp.support.FakeExternalSystems.Request;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.TestJwts;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A source in HTTP mode, switched on by configuration only ({@link DefaultProfileTest}), from
 * {@code POST /integration/loads} to the finished job: the request of {@code docs/05-integration-batch.md}
 * section 3 against a local server, pages followed by cursor, and the cursor kept only for applied batches
 * (INV-L6). No answer here is a 5xx, so no retry waits.
 */
@DefaultProfileTest
class HttpSourceLoadFlowTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FEED_PATH = "/sources/cargo/feeds/ACTUALS";
    private static final String UPDATED = "2027-02-02T00:00:00Z";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    BppProperties properties;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    LoadTestData data;

    @BeforeEach
    void setUp() {
        data = new LoadTestData(properties, jdbc, vessels, trades);
        data.masterData();
    }

    @Test
    void theContextHasTheSourcesInHttpMode() {
        assertThat(properties.integration().sources().cargo().mode()).isEqualTo(BppProperties.SourceMode.HTTP);
        assertThat(properties.integration().sources().cargo().inboxDir()).isNull();
        assertThat(properties.integration().sources().market().mode()).isEqualTo(BppProperties.SourceMode.DISABLED);
    }

    @Test
    @DisplayName("INV-L6 HTTP 원천의 페이지를 커서로 따라 받고, 커서는 배치가 APPLIED가 된 뒤에만 저장해 다음 적재가 그 커서로 요청한다")
    void followsThePagesAndSavesEachCursorOnlyAfterItsBatchIsApplied() throws Exception {
        // What the database held when each request arrived: the saved cursor and the batch statuses.
        List<String> seen = new CopyOnWriteArrayList<>();
        FakeExternalSystems.onSources(request -> {
            seen.add(savedCursor() + " " + data.batchStatuses());
            return switch (String.valueOf(request.query())) {
                case "null" -> page(2, "6000.00", "c-1",
                        LoadTestData.actual("k-1", UPDATED, "VOL_CEU", "5900", null),
                        LoadTestData.actual("k-2", UPDATED, "REV_FREIGHT", "100.00", "USD"));
                case "cursor=c-1" -> page(1, "7500", "c-2", LoadTestData.actual("k-3", UPDATED, "CAP_CEU", "7500", null));
                // No records: nothing to load, and this nextCursor is not saved.
                default -> page(0, "0", "c-3");
            };
        });

        JsonNode job = finishedJob(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(job.get("status").stringValue()).isEqualTo("SUCCEEDED");
        assertThat(job.get("result")).isEqualTo(JSON.readTree("{\"loadBatchIds\": [1, 2]}"));
        assertThat(FakeExternalSystems.requests("/sources/"))
                .extracting(Request::method, Request::path, Request::query)
                .containsExactly(
                        tuple("GET", FEED_PATH, null),
                        tuple("GET", FEED_PATH, "cursor=c-1"),
                        tuple("GET", FEED_PATH, "cursor=c-2"));
        assertThat(seen).containsExactly("- []", "c-1 [APPLIED]", "c-2 [APPLIED, APPLIED]");
        assertThat(savedCursor()).isEqualTo("c-2");
        assertThat(data.count("actual_line")).isEqualTo(3);
        assertThat(data.stagedRecords(1)).containsExactly("k-1 APPLIED", "k-2 APPLIED");

        // The next load starts from the saved cursor.
        FakeExternalSystems.onSources(_ -> page(0, "0", null));
        JsonNode next = finishedJob(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(next.get("result")).isEqualTo(JSON.readTree("{\"loadBatchIds\": []}"));
        assertThat(FakeExternalSystems.requests("/sources/")).last()
                .extracting(Request::path, Request::query).containsExactly(FEED_PATH, "cursor=c-2");
    }

    @Test
    @DisplayName("INV-L6 대사에 실패한 HTTP 페이지의 커서는 저장하지 않고, 다음 적재는 마지막 APPLIED 배치의 커서로 다시 요청한다")
    void keepsTheCursorOfTheLastAppliedBatchWhenAPageFailsReconciliation() throws Exception {
        FakeExternalSystems.onSources(request -> switch (String.valueOf(request.query())) {
            case "null" -> page(1, "5900", "c-1", LoadTestData.actual("k-1", UPDATED, "VOL_CEU", "5900", null));
            // Says three records, sends one.
            case "cursor=c-1" -> page(3, "7500", "c-2", LoadTestData.actual("k-2", UPDATED, "CAP_CEU", "7500", null));
            default -> throw new AssertionError("Fetched past a page that failed reconciliation: " + request.query());
        });

        JsonNode job = finishedJob(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(job.get("status").stringValue()).isEqualTo("SUCCEEDED");
        assertThat(job.get("result")).isEqualTo(JSON.readTree("{\"loadBatchIds\": [1, 2]}"));
        assertThat(data.batchStatuses()).containsExactly("APPLIED", "RECON_FAILED");
        assertThat(savedCursor()).isEqualTo("c-1");
        assertThat(data.count("actual_line")).isEqualTo(1);
        assertThat(FakeExternalSystems.requests("/sources/")).extracting(Request::query)
                .containsExactly(null, "cursor=c-1");

        FakeExternalSystems.onSources(_ -> page(0, "0", null));
        finishedJob(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(FakeExternalSystems.requests("/sources/")).extracting(Request::query)
                .containsExactly(null, "cursor=c-1", "cursor=c-1");
        assertThat(savedCursor()).isEqualTo("c-1");
    }

    @Test
    void aClientErrorFailsTheJobAtOnceWithoutTheAddressTheCursorOrTheBody() throws Exception {
        jdbc.sql("insert into feed_cursor (source_system, feed, cursor_value) values ('CARGO', 'ACTUALS', 'c-secret-9')")
                .update();
        FakeExternalSystems.onSources(_ -> new Reply(400, "{\"error\": \"SECRET-BODY-TEXT bad cursor\"}"));

        JsonNode job = finishedJob(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(job.get("status").stringValue()).isEqualTo("FAILED");
        String errorMessage = job.get("errorMessage").stringValue();
        assertThat(errorMessage)
                .isEqualTo("Fetching CARGO ACTUALS failed: GET /feeds/ACTUALS failed after 1 attempt(s): 400 Bad Request")
                .doesNotContain("127.0.0.1", String.valueOf(FakeExternalSystems.port()), "/sources/", "SECRET",
                        "c-secret-9");
        assertThat(FakeExternalSystems.requests("/sources/")).as("a 4xx is not retried")
                .extracting(Request::path, Request::query).containsExactly(tuple(FEED_PATH, "cursor=c-secret-9"));
        assertThat(data.count("load_batch")).isZero();
        assertThat(savedCursor()).isEqualTo("c-secret-9");
    }

    private JsonNode finishedJob(UUID jobId) throws Exception {
        awaiter.awaitTermination(jobId);
        String body = mvc.perform(get("/api/v1/jobs/{id}", jobId).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    private String savedCursor() {
        return jdbc.sql("""
                        select coalesce(max(cursor_value), '-') from feed_cursor
                        where source_system = 'CARGO' and feed = 'ACTUALS'
                        """)
                .query(String.class)
                .single();
    }

    /** The page of {@code docs/05-integration-batch.md} section 3. */
    private static Reply page(int recordCount, String valueTotal, String nextCursor, String... records) {
        return Reply.json("{\"records\": [" + String.join(", ", records) + "], \"control\": {\"recordCount\": "
                + recordCount + ", \"valueTotal\": \"" + valueTotal + "\"}, \"nextCursor\": "
                + (nextCursor == null ? "null" : "\"" + nextCursor + "\"") + "}");
    }
}
