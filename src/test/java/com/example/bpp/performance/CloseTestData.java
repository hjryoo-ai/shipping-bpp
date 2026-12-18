package com.example.bpp.performance;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.Period;
import com.example.bpp.support.TestJwts;
import java.sql.Types;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * Test data for the month-end close: the golden dataset with {@code FY2027-BUDGET-V1} confirmed (INV-C2),
 * and {@code period_close}, {@code load_batch} and {@code job} rows written with SQL to set up a state.
 */
public final class CloseTestData {

    public static final String PLANNER = "planner";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;
    private final DataSource dataSource;
    private final PlanVersions planVersions;

    public CloseTestData(JdbcClient jdbc, DataSource dataSource, PlanVersions planVersions) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.planVersions = planVersions;
    }

    /** The golden dataset, still {@code DRAFT}; returns the id of {@code FY2027-BUDGET-V1}. */
    public long goldenDraft() {
        return performance().golden();
    }

    /** The golden dataset with {@code FY2027-BUDGET-V1} confirmed; returns its id. */
    public long goldenConfirmed() {
        long version = goldenDraft();
        planVersions.confirm(version, PLANNER);
        return version;
    }

    public PerformanceTestData performance() {
        return new PerformanceTestData(jdbc, dataSource);
    }

    /** A {@code period_close} row; {@code CLOSED} rows get a closer and a time. */
    public void closeRow(String period, String status, long planVersionId, UUID jobId) {
        boolean closed = status.equals("CLOSED");
        jdbc.sql("""
                        insert into period_close (period, status, plan_version_id, job_id, closed_by, closed_at)
                        values (:period, :status, :version, :jobId, :closedBy, :closedAt)
                        """)
                .param("period", Period.parse(period).firstDay())
                .param("status", status)
                .param("version", planVersionId)
                .param("jobId", jobId, Types.OTHER)
                .param("closedBy", closed ? "closer" : null, Types.VARCHAR)
                .param("closedAt", closed ? Instant.parse("2027-01-02T00:00:00Z").atOffset(ZoneOffset.UTC) : null,
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    /** A load batch in this status; returns its id. */
    public long batch(String source, String feed, String status) {
        return jdbc.sql("""
                        insert into load_batch (source_system, feed, status, finished_at)
                        values (:source, :feed, :status,
                                case when :status in ('RECEIVING', 'STAGED') then null
                                     else timestamptz '2027-02-02 00:00:00+00' end)
                        returning id
                        """)
                .param("source", source)
                .param("feed", feed)
                .param("status", status)
                .query(Long.class)
                .single();
    }

    /** A {@code MONTH_END_CLOSE} job row {@code RUNNING}, as the job runner leaves it while a body runs. */
    public UUID runningCloseJob() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into job (id, type, status, requested_by, created_at, started_at)
                        values (:id, 'MONTH_END_CLOSE', 'RUNNING', :by, now(), now())
                        """)
                .param("id", id)
                .param("by", PLANNER)
                .update();
        return id;
    }

    public long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    /** {@code POST /api/v1/closings/{period}} as {@code bpp.close}. */
    public static MockHttpServletRequestBuilder closeRequest(String period, Object planVersionId) {
        return post("/api/v1/closings/{period}", period)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planVersionId\":" + planVersionId + "}");
    }

    /** Starts a close that must be accepted; returns the job id. */
    public static UUID startClose(MockMvc mvc, String period, long planVersionId) throws Exception {
        String body = mvc.perform(closeRequest(period, planVersionId).with(TestJwts.scopes("bpp.close")))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JSON.readTree(body).get("id").stringValue());
    }

    /** {@code GET /api/v1/closings/{period}}'s body. */
    public static String closing(MockMvc mvc, String period) throws Exception {
        return mvc.perform(get("/api/v1/closings/{period}", period).with(TestJwts.scopes("bpp.read")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }
}
