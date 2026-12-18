package com.example.bpp.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import com.example.bpp.support.LockWaits;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * INV-L2 through the API. The first load is held in the middle: the test's own connection locks
 * {@code load_batch}, so the job waits to write its batch row and cannot finish before the competing
 * request arrives. Without the hold a fast job could end first and both requests would be {@code 202}.
 */
@IntegrationTest
class LoadConcurrencyTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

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
        data.copyActualsFixture("cargo", "2027-02-02-cargo");
    }

    @Test
    @DisplayName("INV-L2 같은 원천과 피드의 적재가 도는 동안 둘째 요청은 409 load-in-progress이고 다른 피드는 받는다")
    void aSecondLoadOfTheSameFeedIsRefusedWhileTheFirstRuns() throws Exception {
        UUID first;
        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try {
                lockLoadBatch(blocker);
                first = LoadTestData.startLoad(mvc, "CARGO", "ACTUALS");
                // The job has read the file and waits to write its batch row: it is running, not finished.
                LockWaits.awaitLockWait(jdbc, "insert into load_batch");

                MvcResult second = mvc.perform(load("CARGO", "ACTUALS")).andReturn();
                ProblemMatchers.problem(409, "load-in-progress").match(second);
                assertThat(second.getResponse().getContentAsString())
                        .contains("A load of CARGO ACTUALS is already queued or running");
                // Another (source, feed) is not held. OPS has nothing to read, so its job ends without a batch.
                assertThat(awaiter.awaitTermination(LoadTestData.startLoad(mvc, "OPS", "ACTUALS")).status())
                        .isEqualTo(JobStatus.SUCCEEDED);
                assertThat(jobStatus(first)).isEqualTo("RUNNING");
            } finally {
                blocker.rollback();
            }
        }

        assertThat(awaiter.awaitTermination(first).status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.batchStatuses()).containsExactly("APPLIED");
        assertThat(data.count("job")).as("the refused request wrote no job").isEqualTo(2);
        // Released when the job ended: the next request is accepted again.
        assertThat(awaiter.awaitTermination(LoadTestData.startLoad(mvc, "CARGO", "ACTUALS")).status())
                .isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("INV-L2 같은 원천과 피드의 적재 요청 둘이 동시에 오면 정확히 하나만 202이고 다른 하나는 409다")
    void ofTwoSimultaneousRequestsExactlyOneIsAccepted() throws Exception {
        List<MvcResult> results = new ArrayList<>();
        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try {
                lockLoadBatch(blocker);
                CyclicBarrier start = new CyclicBarrier(2);
                try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                    List<Future<MvcResult>> requests = new ArrayList<>();
                    for (int i = 0; i < 2; i++) {
                        requests.add(executor.submit(() -> {
                            start.await(10, TimeUnit.SECONDS);
                            return mvc.perform(load("CARGO", "ACTUALS")).andReturn();
                        }));
                    }
                    for (Future<MvcResult> request : requests) {
                        results.add(request.get(10, TimeUnit.SECONDS));
                    }
                }
            } finally {
                blocker.rollback();
            }
        }

        List<Integer> statuses = results.stream().map(result -> result.getResponse().getStatus()).sorted().toList();
        assertThat(statuses).containsExactly(202, 409);
        MvcResult accepted = results.stream().filter(result -> result.getResponse().getStatus() == 202)
                .findFirst().orElseThrow();
        MvcResult refused = results.stream().filter(result -> result.getResponse().getStatus() == 409)
                .findFirst().orElseThrow();
        ProblemMatchers.problem(409, "load-in-progress").match(refused);
        UUID jobId = UUID.fromString(
                JSON.readTree(accepted.getResponse().getContentAsString()).get("id").stringValue());
        assertThat(awaiter.awaitTermination(jobId).status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.count("job")).isEqualTo(1);
        assertThat(data.batchStatuses()).containsExactly("APPLIED");
    }

    private static void lockLoadBatch(Connection blocker) throws Exception {
        try (Statement statement = blocker.createStatement()) {
            statement.execute("lock table load_batch in exclusive mode");
        }
    }

    private String jobStatus(UUID jobId) {
        return jdbc.sql("select status from job where id = :id").param("id", jobId).query(String.class).single();
    }

    private static org.springframework.test.web.servlet.RequestBuilder load(String source, String feed) {
        return post("/api/v1/integration/loads")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"" + source + "\",\"feed\":\"" + feed + "\"}")
                .with(TestJwts.scopes("bpp.integration"));
    }
}
