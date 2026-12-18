package com.example.bpp.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.batch.autoconfigure.JobLauncherApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Spring Batch runs only the load job, from integration code, on the JDBC job repository. */
@IntegrationTest
class BatchConfigurationTests {

    @Autowired
    ApplicationContext context;

    @Autowired
    Environment environment;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    JobAwaiter awaiter;

    @Autowired
    BppProperties properties;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Test
    void runsNoJobAtStartup() {
        assertThat(context.getBeanNamesForType(JobLauncherApplicationRunner.class)).isEmpty();
        assertThat(context.getBeansOfType(Job.class)).isEmpty();
        assertThat(environment.getProperty("spring.batch.job.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("spring.batch.jdbc.initialize-schema")).isEqualTo("never");
        assertThat(context.getBeansOfType(JobRepository.class)).hasSize(1);
    }

    @Test
    void recordsEachLoadBatchAsOneJobInstanceInTheJdbcRepository() throws Exception {
        LoadTestData data = new LoadTestData(properties, jdbc, vessels, trades);
        data.masterData();
        data.copyActualsFixture("cargo", "2027-02-02-cargo");

        awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(jdbc.sql("""
                        select i.job_name || ' ' || p.parameter_name || '=' || p.parameter_value || ' ' || e.status
                        from batch_job_instance i
                        join batch_job_execution e on e.job_instance_id = i.job_instance_id
                        join batch_job_execution_params p on p.job_execution_id = e.job_execution_id
                        """).query(String.class).list())
                .containsExactly("loadJob loadBatchId=1 COMPLETED");
        assertThat(jdbc.sql("""
                        select s.step_name || ' ' || s.status || ' ' || s.write_count
                        from batch_step_execution s order by s.step_execution_id
                        """).query(String.class).list())
                .containsExactly("stage COMPLETED 0", "reconcile COMPLETED 0", "apply COMPLETED 5");
    }

    @Test
    void stopsAfterReconcileWhenTheBatchDoesNotReconcile() throws Exception {
        LoadTestData data = new LoadTestData(properties, jdbc, vessels, trades);
        data.writeFile("cargo", "actuals", "a", List.of(LoadTestData.actual("k", "2027-02-02T00:00:00Z", "VOL_CEU",
                "1", null)), LoadTestData.control(2, "1"));

        awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS"));

        assertThat(jdbc.sql("select step_name || ' ' || exit_code from batch_step_execution order by step_execution_id")
                .query(String.class).list())
                .containsExactly("stage COMPLETED", "reconcile RECON_FAILED");
    }
}
