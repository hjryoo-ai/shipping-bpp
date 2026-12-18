package com.example.bpp.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobView;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The M3 completion scenario in file mode, started through {@code POST /api/v1/integration/loads} and
 * awaited through the job: the golden actual files of {@code fixtures/inbox}.
 */
@IntegrationTest
class FileLoadScenarioTests {

    @Autowired
    MockMvc mvc;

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

    LoadTestData data;

    @BeforeEach
    void masterData() {
        data = new LoadTestData(properties, jdbc, vessels, trades);
        data.masterData();
    }

    @Test
    void loadsTheThreeGoldenFilesIntoTwentyActualLines() throws Exception {
        data.copyGoldenActuals();

        List<JobView> jobs = loadAllThree();

        assertThat(jobs).extracting(JobView::status).containsOnly(JobStatus.SUCCEEDED);
        assertThat(jobs).extracting(job -> job.result().get("loadBatchIds"))
                .containsExactly(List.of(1), List.of(2), List.of(3));
        assertThat(data.count("actual_line")).isEqualTo(20);
        assertThat(data.batchStatuses()).containsExactly("APPLIED", "APPLIED", "APPLIED");
        assertThat(jdbc.sql("select sum(applied_count) from load_batch").query(Integer.class).single()).isEqualTo(20);
        assertThat(jdbc.sql("""
                        select source_system || ' ' || received_count || ' ' || control_count || ' ' || control_total
                               || ' ' || staged_total
                        from load_batch order by id
                        """).query(String.class).list())
                .containsExactly(
                        "CARGO 5 5 16843800.0000 16843800.0000",
                        "FINANCE 11 11 689350000.0000 689350000.0000",
                        "OPS 4 4 25212.0000 25212.0000");
        assertThat(data.files("cargo", "actuals", "")).isEmpty();
        assertThat(data.files("cargo", "actuals", "done"))
                .containsExactly("2027-02-02-cargo.ctl.json", "2027-02-02-cargo.jsonl");
    }

    @Test
    @DisplayName("INV-L5 같은 파일을 다시 적재하면 20건 모두 SKIPPED이고 실적은 그대로다")
    void reloadingTheSameFilesSkipsEveryRecord() throws Exception {
        data.copyGoldenActuals();
        loadAllThree();
        List<String> before = actualLines();

        data.copyGoldenActuals();
        List<JobView> again = loadAllThree();

        assertThat(again).extracting(JobView::status).containsOnly(JobStatus.SUCCEEDED);
        assertThat(data.batchStatuses()).containsExactly("APPLIED", "APPLIED", "APPLIED", "APPLIED", "APPLIED", "APPLIED");
        assertThat(jdbc.sql("""
                        select sum(skipped_count) || ' ' || sum(applied_count) || ' ' || sum(rejected_count)
                        from load_batch where id > 3
                        """).query(String.class).single())
                .isEqualTo("20 0 0");
        assertThat(jdbc.sql("select count(*) from stg_record where load_batch_id > 3 and status = 'SKIPPED'")
                .query(Integer.class).single()).isEqualTo(20);
        assertThat(actualLines()).isEqualTo(before).hasSize(20);
    }

    @Test
    @DisplayName("INV-L1 대조값의 합계가 1만큼 다르면 RECON_FAILED이고 한 건도 반영하지 않으며 파일은 failed/로 간다")
    void aControlTotalOffByOneFailsReconciliationAndAppliesNothing() throws Exception {
        data.copyActualsFixture("cargo", "2027-02-02-cargo");
        Path control = data.feedFolder("cargo", "actuals").resolve("2027-02-02-cargo.ctl.json");
        Files.writeString(control, "{\"recordCount\": 5, \"valueTotal\": \"16843801\"}", StandardCharsets.UTF_8);

        JobView job = awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(job.result()).containsEntry("loadBatchIds", List.of(1));
        assertThat(data.batchStatuses()).containsExactly("RECON_FAILED");
        assertThat(data.count("actual_line")).isZero();
        assertThat(jdbc.sql("select applied_count + skipped_count + rejected_count from load_batch")
                .query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select finished_at is not null from load_batch").query(Boolean.class).single()).isTrue();
        assertThat(data.stagedRecords(1)).allMatch(record -> record.endsWith(" RECEIVED")).hasSize(5);
        assertThat(data.files("cargo", "actuals", "")).isEmpty();
        assertThat(data.files("cargo", "actuals", "failed"))
                .containsExactly("2027-02-02-cargo.ctl.json", "2027-02-02-cargo.jsonl");
    }

    private List<JobView> loadAllThree() throws Exception {
        JobView cargo = awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));
        JobView finance = awaiter.awaitTermination(LoadTestData.startLoad(mvc, "FINANCE", "ACTUALS"));
        JobView ops = awaiter.awaitTermination(LoadTestData.startLoad(mvc, "OPS", "ACTUALS"));
        return List.of(cargo, finance, ops);
    }

    @Test
    void loadsDifferentSourcesAtTheSameTime() throws Exception {
        data.copyGoldenActuals();

        UUID cargo = LoadTestData.startLoad(mvc, "CARGO", "ACTUALS");
        UUID finance = LoadTestData.startLoad(mvc, "FINANCE", "ACTUALS");
        UUID ops = LoadTestData.startLoad(mvc, "OPS", "ACTUALS");

        assertThat(List.of(awaiter.awaitTermination(cargo), awaiter.awaitTermination(finance),
                awaiter.awaitTermination(ops))).extracting(JobView::status).containsOnly(JobStatus.SUCCEEDED);
        assertThat(data.count("actual_line")).isEqualTo(20);
        assertThat(data.batchStatuses()).containsOnly("APPLIED").hasSize(3);
    }

    private List<String> actualLines() {
        return jdbc.sql("""
                        select source_system || ' ' || source_key || ' ' || value || ' ' || coalesce(currency, '-')
                               || ' ' || source_updated_at || ' ' || load_batch_id
                        from actual_line order by source_system, source_key
                        """).query(String.class).list();
    }
}
