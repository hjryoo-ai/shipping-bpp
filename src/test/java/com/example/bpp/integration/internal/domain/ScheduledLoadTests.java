package com.example.bpp.integration.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.integration.LoadTestData;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobView;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** A scheduled run, called directly: no test waits for a cron trigger. */
@IntegrationTest
class ScheduledLoadTests {

    @Autowired
    LoadService loads;

    @Autowired
    LoadGate gate;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    BppProperties properties;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Test
    void loadsVoyagesBeforeTheActualsThatPointToThem() {
        LoadTestData data = new LoadTestData(properties, jdbc, vessels, trades);
        data.masterData();
        data.writeFile("ops", "actuals", "a", List.of(LoadTestData.actual("o-1", "2027-02-02T00:00:00Z", "DAYS_VOYAGE",
                "30", null).replace("\"voyageNo\":null", "\"voyageNo\":\"EU2701A\"")), LoadTestData.control(1, "30"));
        data.writeFile("ops", "voyages", "v", List.of(LoadTestData.voyage("V-1", "EU2701A")), LoadTestData.control(1, null));

        JobView job = awaiter.awaitTermination(loads.startScheduled(SourceSystem.OPS).orElseThrow().id());

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(job.result()).containsEntry("loadBatchIds", List.of(1, 2));
        assertThat(jdbc.sql("select feed || ' ' || status from load_batch order by id").query(String.class).list())
                .containsExactly("VOYAGES APPLIED", "ACTUALS APPLIED");
        assertThat(jdbc.sql("select v.voyage_no from actual_line a join voyage v on v.id = a.voyage_id")
                .query(String.class).single()).isEqualTo("EU2701A");
        assertThat(jdbc.sql("select requested_by from job").query(String.class).single()).isEqualTo(LoadService.SCHEDULER);
    }

    @Test
    void skipsADisabledSourceOrASourceThatIsLoading() {
        assertThat(loads.startScheduled(SourceSystem.MARKET)).isEmpty();
        assertThat(loads.startScheduled(SourceSystem.CRM)).isEmpty();

        LoadGate.Claim held = gate.tryClaim(List.of(new LoadGate.Key(SourceSystem.OPS, Feed.ACTUALS)), id -> false)
                .orElseThrow();
        try {
            assertThat(loads.startScheduled(SourceSystem.OPS)).isEmpty();
            assertThat(gate.isHeld(new LoadGate.Key(SourceSystem.OPS, Feed.VOYAGES))).isFalse();
        } finally {
            gate.release(held);
        }
        assertThat(jdbc.sql("select count(*) from job").query(Integer.class).single()).isZero();
    }

    @Test
    void schedulesEnabledSourcesWithACron() {
        BppProperties.Source off = new BppProperties.Source(BppProperties.SourceMode.DISABLED, null, null, "0 0 2 * * *");
        BppProperties.Source file = new BppProperties.Source(BppProperties.SourceMode.FILE,
                java.nio.file.Path.of("/inbox"), null, "0 0 3 * * *");
        BppProperties.Source noCron = new BppProperties.Source(BppProperties.SourceMode.FILE,
                java.nio.file.Path.of("/inbox"), null, null);
        BppProperties scheduled = new BppProperties(properties.plan(),
                new BppProperties.Integration(500, new BppProperties.Sources(file, noCron, off, file, file)),
                properties.deployment());
        SourceFeedClient any = new StubFeedClient(SourceSystem.OPS);
        SourceFeedClients clients = new SourceFeedClients(Map.of(
                SourceSystem.OPS, any, SourceSystem.CARGO, any, SourceSystem.CRM, any, SourceSystem.MARKET, any));

        assertThat(LoadScheduling.schedules(scheduled, clients)).containsExactly(
                new LoadScheduling.Schedule(SourceSystem.OPS, "0 0 3 * * *"),
                new LoadScheduling.Schedule(SourceSystem.MARKET, "0 0 3 * * *"));
    }
}
