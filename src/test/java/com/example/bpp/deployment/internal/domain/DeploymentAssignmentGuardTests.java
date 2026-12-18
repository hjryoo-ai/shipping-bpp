package com.example.bpp.deployment.internal.domain;

import static com.example.bpp.deployment.DeploymentTestData.APRIL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.deployment.DeploymentTestData;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.NewPlanVersion;
import com.example.bpp.planning.PlanVersionType;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.Period;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The database guard behind INV-D2 ({@code trg_deployment_assignment_guard}, V4): direct SQL on the deployment
 * plan of a confirmed version fails with SQLSTATE 23514, and every path the application takes still works.
 */
@IntegrationTest
class DeploymentAssignmentGuardTests {

    private static final String CHECK_VIOLATION = "23514";
    private static final String ACTOR = "planner-1";

    @Autowired
    DeploymentService deployment;

    @Autowired
    PlanVersions planVersions;

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JobAwaiter awaiter;

    DeploymentTestData data;
    long rates;
    long version;

    @BeforeEach
    void setUp() {
        data = new DeploymentTestData(vessels, trades, fxRateSets, planVersions, jdbc);
        data.fleet();
        rates = data.rates();
        version = data.draft("FY2027-BUDGET-V1", rates);
        data.exampleDemand(version);
    }

    // Refused on a confirmed version

    @Test
    @DisplayName("INV-D2 DB 트리거가 확정된 버전의 배정 삽입을 막는다(SQLSTATE 23514)")
    void triggerRefusesAnInsertIntoAConfirmedVersion() {
        exampleByHand();
        planVersions.confirm(version, ACTOR);
        List<String> before = data.storedDeployment(version);

        assertCheckViolation(() -> insertAssignment(version, "2027-05", "9000011", "T2", "1.00"));

        assertThat(data.storedDeployment(version)).isEqualTo(before);
    }

    @Test
    @DisplayName("INV-D2 DB 트리거가 확정된 버전의 배정 수정을 막는다(SQLSTATE 23514)")
    void triggerRefusesAnUpdateOfAConfirmedVersion() {
        exampleByHand();
        planVersions.confirm(version, ACTOR);
        long draft = data.draft("FY2027-BUDGET-V2", rates);
        List<String> before = data.storedDeployment(version);

        assertCheckViolation(() -> jdbc.sql("update deployment_assignment set voyages = voyages + 0.01 where plan_version_id = :id")
                .param("id", version).update());
        // Moving rows out of the confirmed version is a change too.
        assertCheckViolation(() -> jdbc.sql("update deployment_assignment set plan_version_id = :draft where plan_version_id = :id")
                .param("draft", draft).param("id", version).update());

        assertThat(data.storedDeployment(version)).isEqualTo(before);
        assertThat(data.storedDeployment(draft)).isEmpty();
    }

    @Test
    @DisplayName("INV-D2 DB 트리거가 DRAFT 버전의 배정을 확정된 버전으로 옮기는 수정을 막는다(SQLSTATE 23514)")
    void triggerRefusesMovingAnAssignmentIntoAConfirmedVersion() {
        long confirmed = data.draft("FY2027-BUDGET-V0", rates);
        planVersions.putLines(confirmed, List.of(DeploymentTestData.quantity(APRIL, "T1", "VOL_CEU", "1"),
                DeploymentTestData.quantity(APRIL, "T1", "CAP_CEU", "1")), ACTOR);
        planVersions.confirm(confirmed, ACTOR);
        exampleByHand();
        List<String> before = data.storedDeployment(version);

        assertCheckViolation(() -> jdbc.sql("update deployment_assignment set plan_version_id = :confirmed where plan_version_id = :id")
                .param("confirmed", confirmed).param("id", version).update());

        assertThat(data.storedDeployment(version)).isEqualTo(before);
        assertThat(data.storedDeployment(confirmed)).isEmpty();
    }

    @Test
    @DisplayName("INV-D2 DB 트리거가 확정된 버전의 배정 삭제를 막는다(SQLSTATE 23514)")
    void triggerRefusesADeleteFromAConfirmedVersion() {
        exampleByHand();
        planVersions.confirm(version, ACTOR);
        List<String> before = data.storedDeployment(version);

        assertCheckViolation(() -> jdbc.sql("delete from deployment_assignment where plan_version_id = :id")
                .param("id", version).update());

        assertThat(data.storedDeployment(version)).isEqualTo(before).hasSize(3);
    }

    // Still works

    @Test
    @DisplayName("INV-D2 DB 트리거는 DRAFT 버전의 배정 변경을 막지 않는다")
    void triggerLetsTheDeploymentOfADraftChange() {
        exampleByHand();

        insertAssignment(version, "2027-05", "9000011", "T2", "1.00");
        int updated = jdbc.sql("update deployment_assignment set voyages = 0.50 where plan_version_id = :id "
                        + "and period = date '2027-04-01' and voyages = 1.00")
                .param("id", version).update();
        int deleted = jdbc.sql("delete from deployment_assignment where plan_version_id = :id and period = date '2027-05-01'")
                .param("id", version).update();

        assertThat(updated).isEqualTo(1);
        assertThat(deleted).isEqualTo(1);
        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 0.50 6000.0000 MANUAL",
                "2027-04 9000012 T1 0.60 3000.0000 MANUAL",
                "2027-04 9000012 T2 0.80 4000.0000 MANUAL");
    }

    @Test
    void aDraftVersionStillSavesItsDeploymentAndTheOptimizerResult() {
        exampleByHand();
        assertThat(data.storedDeployment(version)).hasSize(3);

        JobView job = awaiter.awaitTermination(
                deployment.startOptimization(version, List.of(Period.parse(APRIL)), ACTOR).id());

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.0000 OPTIMIZER",
                "2027-04 9000012 T1 0.60 3000.0000 OPTIMIZER",
                "2027-04 9000012 T2 0.80 4000.0000 OPTIMIZER");
    }

    @Test
    void aVersionWithAssignmentsCanStillBeConfirmed() {
        exampleByHand();

        PlanVersionView confirmed = planVersions.confirm(version, ACTOR);

        assertThat(confirmed.status().name()).isEqualTo("CONFIRMED");
        assertThat(data.storedDeployment(version)).hasSize(3);
    }

    @Test
    @DisplayName("INV-P8 확정된 버전을 원본으로 복사하면 새 DRAFT 버전에 배정이 들어가고 그 배정은 바꿀 수 있다")
    void aConfirmedVersionCanStillBeCopiedAndTheCopyChanged() {
        exampleByHand();
        planVersions.confirm(version, ACTOR);

        PlanVersionView copy = planVersions.create(
                new NewPlanVersion("FY2027-FC-Q2", PlanVersionType.FORECAST, 2027, version, null, null), "copier");

        assertThat(copy.status().name()).isEqualTo("DRAFT");
        assertThat(data.storedDeployment(copy.id())).isEqualTo(data.storedDeployment(version)).hasSize(3);

        deployment.replace(copy.id(), List.of(input(APRIL, "9000011", "T2", "1.00")), ACTOR);

        assertThat(data.storedDeployment(copy.id())).containsExactly("2027-04 9000011 T2 1.00 6000.0000 MANUAL");
        assertThat(data.storedDeployment(version)).hasSize(3);
    }

    @Test
    void aDraftVersionWithAssignmentsCanStillBeDeleted() {
        exampleByHand();

        planVersions.delete(version, ACTOR);

        assertThat(jdbc.sql("select count(*) from deployment_assignment").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from plan_version").query(Long.class).single()).isZero();
    }

    /** The documented example entered by hand: T1 9000 CEU and T2 4000 CEU in April. */
    private void exampleByHand() {
        deployment.replace(version, List.of(
                input(APRIL, "9000011", "T1", "1.00"),
                input(APRIL, "9000012", "T1", "0.60"),
                input(APRIL, "9000012", "T2", "0.80")), ACTOR);
    }

    private void insertAssignment(long versionId, String period, String vessel, String trade, String voyages) {
        jdbc.sql("""
                        insert into deployment_assignment
                            (plan_version_id, period, vessel_id, trade_id, voyages, capacity_ceu, source, updated_by)
                        select :versionId, to_date(:period, 'YYYY-MM'), v.id, t.id, cast(:voyages as numeric),
                               cast(:voyages as numeric) * v.capacity_ceu, 'MANUAL', 'sql'
                        from vessel v, trade t where v.imo_number = :vessel and t.code = :trade
                        """)
                .param("versionId", versionId)
                .param("period", period)
                .param("vessel", vessel)
                .param("trade", trade)
                .param("voyages", voyages)
                .update();
    }

    private static AssignmentInput input(String period, String vessel, String trade, String voyages) {
        return new AssignmentInput(Period.parse(period), vessel, trade, new BigDecimal(voyages));
    }

    /** The statement fails with SQLSTATE 23514 raised by the deployment guard. */
    private static void assertCheckViolation(Runnable statement) {
        assertThatThrownBy(statement::run).satisfies(thrown -> {
            SQLException sql = null;
            for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException found) {
                    sql = found;
                }
            }
            assertThat(sql != null).as("SQLException in the cause chain of %s", thrown).isTrue();
            assertThat(sql.getSQLState()).isEqualTo(CHECK_VIOLATION);
            assertThat(sql.getMessage()).contains("is confirmed; its deployment plan cannot be changed");
        });
    }
}
