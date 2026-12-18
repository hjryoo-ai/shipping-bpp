package com.example.bpp.planning;

import static com.example.bpp.planning.PlanningTestData.amount;
import static com.example.bpp.planning.PlanningTestData.quantity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.shared.Period;
import com.example.bpp.support.HeldTransaction;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.LockWaits;
import com.example.bpp.support.ProblemMatchers;
import com.example.bpp.support.TestJwts;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Races on one plan version, decided by the version row lock ({@code docs/02-domain-model.md} section 3).
 * One operation is held in an open transaction, the other is sent through the API and waits for the lock
 * ({@code pg_stat_activity}), then the first commits. Both orders are covered.
 */
@IntegrationTest
class PlanVersionConcurrencyTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Period JAN = Period.parse("2027-01");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    PlanVersions planVersions;

    @Autowired
    PlatformTransactionManager transactionManager;

    PlanningTestData data;
    long version;

    @BeforeEach
    void setUp() {
        data = new PlanningTestData(trades, fxRateSets, planVersions, jdbc);
        data.trades();
        version = data.draft("FY2027-BUDGET-V1", data.budgetRates());
    }

    // Confirmation and line changes

    @Test
    @DisplayName("INV-P1 확정이 버전 행을 잠그고 있으면 수치 입력은 기다렸다가 409 plan-version-not-draft가 되고 수치는 그대로다")
    void aLineChangeWaitsForAConcurrentConfirmationAndIsThenRefused() throws Exception {
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                quantity("2027-01", "KR-EU", "CAP_CEU", "15000"));
        List<String> before = data.storedLines(version);

        MvcResult change;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                HeldTransaction confirmation = HeldTransaction.start(transactionManager,
                        () -> planVersions.confirm(version, "confirmer"))) {
            Future<MvcResult> pending = executor.submit(() -> perform(put("/api/v1/plan-versions/{id}/lines", version)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"lines": [{"period": "2027-01", "tradeCode": "KR-EU", "accountCode": "REV_FREIGHT",
                                        "value": "9600000", "currency": "USD"}]}""")
                    .with(TestJwts.scopes("bpp.plan.write"))));
            LockWaits.awaitLockWait(jdbc, "plan_version");
            confirmation.commit();
            change = pending.get(10, TimeUnit.SECONDS);
        }

        ProblemMatchers.problem(409, "plan-version-not-draft").match(change);
        assertThat(data.status(version)).isEqualTo("CONFIRMED");
        assertThat(data.storedLines(version)).isEqualTo(before);
    }

    @Test
    @DisplayName("INV-P6 수치 입력이 버전 행을 잠그고 있으면 확정은 기다렸다가 그 입력이 반영된 수치로 확정한다")
    void aConfirmationWaitsForAConcurrentLineChangeAndConfirmsTheLinesItWrote() throws Exception {
        // VOL_CEU without CAP_CEU: not confirmable until the held change commits.
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"));

        MvcResult confirmation;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                HeldTransaction change = HeldTransaction.start(transactionManager, () -> {
                    planVersions.putLines(version, List.of(quantity("2027-01", "KR-EU", "CAP_CEU", "15000")), "writer");
                    return null;
                })) {
            Future<MvcResult> pending = executor.submit(() -> perform(post("/api/v1/plan-versions/{id}/confirm", version)
                    .with(TestJwts.scopes("bpp.plan.confirm"))));
            LockWaits.awaitLockWait(jdbc, "plan_version");
            change.commit();
            confirmation = pending.get(10, TimeUnit.SECONDS);
        }

        assertThat(confirmation.getResponse().getStatus())
                .as(confirmation.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(JSON.readTree(confirmation.getResponse().getContentAsString()).get("status").stringValue())
                .isEqualTo("CONFIRMED");
        assertThat(data.storedLines(version)).containsExactly(
                "2027-01 KR-EU VOL_CEU 12000.0000", "2027-01 KR-EU CAP_CEU 15000.0000");
    }

    @Test
    @DisplayName("INV-P6 수치 입력이 먼저 CAP_CEU를 지우면 기다린 확정은 지워진 뒤의 수치로 판정해 422가 된다")
    void aConfirmationThatWaitedJudgesTheLinesAfterTheChangeAndRefuses() throws Exception {
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                quantity("2027-01", "KR-EU", "CAP_CEU", "15000"));

        MvcResult confirmation;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                HeldTransaction change = HeldTransaction.start(transactionManager, () -> {
                    planVersions.putLines(version,
                            List.of(new PlanLineInput(JAN, "KR-EU", "CAP_CEU", null, null)), "writer");
                    return null;
                })) {
            Future<MvcResult> pending = executor.submit(() -> perform(post("/api/v1/plan-versions/{id}/confirm", version)
                    .with(TestJwts.scopes("bpp.plan.confirm"))));
            LockWaits.awaitLockWait(jdbc, "plan_version");
            change.commit();
            confirmation = pending.get(10, TimeUnit.SECONDS);
        }

        ProblemMatchers.problem(422, "plan-version-not-confirmable").match(confirmation);
        assertThat(errors(confirmation)).containsExactly(
                "lines[2027-01/KR-EU/VOL_CEU]: No CAP_CEU for KR-EU in 2027-01, which has VOL_CEU");
        assertThat(data.status(version)).isEqualTo("DRAFT");
        assertThat(data.isLocked(fxRateSetOf(version))).isFalse();
        assertThat(data.storedLines(version)).containsExactly("2027-01 KR-EU VOL_CEU 12000.0000");
    }

    // Copy and delete

    @Test
    @DisplayName("INV-P8 복사가 진행 중인 원본을 지우려 하면 삭제는 기다렸다가 복사본의 원본이라 400이 되고 둘 다 남는다")
    void deletingTheBaseOfACopyInProgressWaitsAndIsThenRefused() throws Exception {
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                amount("2027-01", "KR-EU", "COST_PORT", "400000", "EUR"));

        MvcResult deletion;
        long copy;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                HeldTransaction copying = HeldTransaction.start(transactionManager,
                        () -> planVersions.create(copyOf(version), "copier"))) {
            Future<MvcResult> pending = executor.submit(() -> perform(delete("/api/v1/plan-versions/{id}", version)
                    .with(TestJwts.scopes("bpp.plan.write"))));
            LockWaits.awaitLockWait(jdbc, "plan_version");
            copy = ((PlanVersionView) copying.commit()).id();
            deletion = pending.get(10, TimeUnit.SECONDS);
        }

        ProblemMatchers.problem(400, "validation-failed").match(deletion);
        assertThat(errors(deletion)).containsExactly(
                "planVersionId: Plan version FY2027-BUDGET-V1 is the base of FY2027-BUDGET-V2 and cannot be deleted");
        assertThat(data.status(version)).isEqualTo("DRAFT");
        assertThat(data.storedLines(copy)).isEqualTo(data.storedLines(version)).hasSize(2);
        assertThat(jdbc.sql("select base_version_id from plan_version where id = :id").param("id", copy)
                .query(Long.class).single()).isEqualTo(version);
    }

    @Test
    @DisplayName("INV-P8 지우는 중인 버전을 복사하려 하면 복사는 기다렸다가 원본이 없어 400이 되고 원본 없는 복사본은 생기지 않는다")
    void copyingAVersionBeingDeletedWaitsAndIsThenRefused() throws Exception {
        data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"));

        MvcResult copy;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                HeldTransaction deletion = HeldTransaction.start(transactionManager, () -> {
                    planVersions.delete(version, "deleter");
                    return null;
                })) {
            Future<MvcResult> pending = executor.submit(() -> perform(post("/api/v1/plan-versions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            {"code": "FY2027-BUDGET-V2", "type": "BUDGET", "fiscalYear": 2027, "baseVersionId": %d}"""
                            .formatted(version))
                    .with(TestJwts.scopes("bpp.plan.write"))));
            LockWaits.awaitLockWait(jdbc, "plan_version");
            deletion.commit();
            copy = pending.get(10, TimeUnit.SECONDS);
        }

        ProblemMatchers.problem(400, "validation-failed").match(copy);
        assertThat(errors(copy)).containsExactly("baseVersionId: Plan version " + version + " does not exist");
        assertThat(data.count("plan_version")).isZero();
        assertThat(data.count("plan_line")).isZero();
    }

    private MvcResult perform(RequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn();
    }

    private static NewPlanVersion copyOf(long baseVersionId) {
        return new NewPlanVersion("FY2027-BUDGET-V2", PlanVersionType.BUDGET, 2027, baseVersionId, null, null);
    }

    private long fxRateSetOf(long planVersionId) {
        return jdbc.sql("select fx_rate_set_id from plan_version where id = :id").param("id", planVersionId)
                .query(Long.class).single();
    }

    /** {@code pointer: message} per item of {@code errors}. */
    private static List<String> errors(MvcResult result) throws Exception {
        JsonNode problem = JSON.readTree(result.getResponse().getContentAsString());
        List<String> errors = new ArrayList<>();
        for (JsonNode error : problem.get("errors")) {
            JsonNode pointer = error.get("pointer");
            errors.add((pointer == null || pointer.isNull() ? "" : pointer.stringValue() + ": ")
                    + error.get("message").stringValue());
        }
        return errors;
    }
}
