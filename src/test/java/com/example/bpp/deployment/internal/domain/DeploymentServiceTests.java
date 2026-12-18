package com.example.bpp.deployment.internal.domain;

import static com.example.bpp.deployment.DeploymentTestData.APRIL;
import static com.example.bpp.deployment.DeploymentTestData.amount;
import static com.example.bpp.deployment.DeploymentTestData.quantity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.DeploymentSolution;
import com.example.bpp.deployment.DeploymentTestData;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.NewTrade;
import com.example.bpp.masterdata.NewVessel;
import com.example.bpp.masterdata.Ownership;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.NewPlanVersion;
import com.example.bpp.planning.PlanVersionType;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.platform.JobView;
import com.example.bpp.platform.UserVisibleMessage;
import com.example.bpp.shared.FxRateMissingException;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.PlanVersionNotDraftException;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import com.example.bpp.support.IntegrationTest;
import com.example.bpp.support.JobAwaiter;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The deployment module through its service: INV-D1 to INV-D3, the deployment part of INV-P8, the problem
 * built from the plan, and optimization jobs with the configured heuristic and with optimizers that return
 * results the module must refuse.
 */
@IntegrationTest
class DeploymentServiceTests {

    static final String ACTOR = "planner-1";

    @Autowired
    DeploymentService deployment;

    @Autowired
    ProblemBuilder problems;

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

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    ApplicationContext context;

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

    // INV-D1

    @Test
    @DisplayName("INV-D1 한 선박의 한 달 사용 일수가 그 달의 일수를 넘는 배선 계획은 저장하지 않는다")
    void rejectsAVesselThatWouldSailMoreDaysThanTheMonthHas() {
        exampleByHand();
        List<String> before = data.storedDeployment(version);
        List<String> capacityBefore = data.storedCapacity(version);

        ValidationFailedException failure = catchThrowableOfType(ValidationFailedException.class,
                () -> deployment.replace(version, List.of(
                        input(APRIL, "9000011", "T1", "1.00"),
                        input(APRIL, "9000012", "T1", "0.60"),
                        input(APRIL, "9000012", "T2", "1.20")), ACTOR));

        String message = "INV-D1: vessel 9000012 would sail 36.00 days in 2027-04, which has 30 days";
        assertThat(failure.errors()).containsExactly(
                Violation.at("assignments[1].voyages", message), Violation.at("assignments[2].voyages", message));
        assertThat(data.storedDeployment(version)).isEqualTo(before);
        assertThat(data.storedCapacity(version)).isEqualTo(capacityBefore);
    }

    @Test
    @DisplayName("INV-D1 사용 일수가 그 달의 일수와 같으면 저장하고, 2월은 28일이 기준이다")
    void acceptsAFullMonthAndUsesTheLengthOfEachMonth() {
        deployment.replace(version, List.of(input(APRIL, "9000012", "T1", "0.60"), input(APRIL, "9000012", "T2", "0.80")),
                ACTOR);

        assertThat(data.storedDeployment(version)).hasSize(2);
        ValidationFailedException failure = catchThrowableOfType(ValidationFailedException.class,
                () -> deployment.replace(version, List.of(input("2027-02", "9000011", "T1", "1.00")), ACTOR));
        assertThat(failure.errors()).containsExactly(Violation.at("assignments[0].voyages",
                "INV-D1: vessel 9000011 would sail 30.00 days in 2027-02, which has 28 days"));
    }

    // INV-D2

    @Test
    @DisplayName("INV-D2 확정된 버전의 배선 계획은 바꿀 수 없고 최적화도 시작하지 않는다")
    void refusesAConfirmedVersion() {
        exampleByHand();
        planVersions.confirm(version, ACTOR);
        List<String> before = data.storedDeployment(version);

        assertThatThrownBy(() -> deployment.replace(version, List.of(input(APRIL, "9000011", "T2", "1.00")), ACTOR))
                .isInstanceOf(PlanVersionNotDraftException.class)
                .hasMessage("Plan version FY2027-BUDGET-V1 is CONFIRMED. Copy it to a new version to make changes.");
        assertThatThrownBy(() -> deployment.startOptimization(version, List.of(Period.parse(APRIL)), ACTOR))
                .isInstanceOf(PlanVersionNotDraftException.class);
        assertThat(data.storedDeployment(version)).isEqualTo(before);
        assertThat(count("job")).isZero();
    }

    @Test
    @DisplayName("INV-D2 확정이 버전 행을 잠그고 있으면 배선 저장은 기다렸다가 확정된 버전을 보고 거부한다")
    void waitsForAConcurrentConfirmationAndThenRefuses() throws Exception {
        exampleByHand();
        List<String> before = data.storedDeployment(version);
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> confirmation = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(_ -> {
                        planVersions.confirm(version, "confirmer");
                        confirmed.countDown();
                        await(release);
                    }));
            assertThat(confirmed.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> change = executor.submit(
                    () -> deployment.replace(version, List.of(input(APRIL, "9000011", "T2", "1.00")), ACTOR));
            awaitBlockedOnALock();
            release.countDown();
            confirmation.get(10, TimeUnit.SECONDS);

            assertThatThrownBy(() -> change.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PlanVersionNotDraftException.class);
        }
        assertThat(data.storedDeployment(version)).isEqualTo(before);
    }

    @Test
    void anUnknownVersionIsNotFound() {
        assertThatThrownBy(() -> deployment.replace(version + 99, List.of(input(APRIL, "9000011", "T1", "1")), ACTOR))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> deployment.list(version + 99, null)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> deployment.startOptimization(version + 99, List.of(Period.parse(APRIL)), ACTOR))
                .isInstanceOf(NotFoundException.class);
    }

    // INV-D3

    @Test
    @DisplayName("INV-D3 배선 계획을 저장하면 영향받은 (월, 항로)의 CAP_CEU를 공급 선복의 합으로 다시 쓴다")
    void rewritesCapacityOfTheDeployedTrades() {
        trades.create(new NewTrade("T3", "Trade three", "KOREA", "OCEANIA", 20));
        planVersions.putLines(version, List.of(
                quantity(APRIL, "T1", "CAP_CEU", "1"),
                quantity(APRIL, "T3", "CAP_CEU", "4321")), ACTOR);

        exampleByHand();

        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.0000 MANUAL",
                "2027-04 9000012 T1 0.60 3000.0000 MANUAL",
                "2027-04 9000012 T2 0.80 4000.0000 MANUAL");
        // T3 was never deployed: its CAP_CEU entered by hand stays.
        assertThat(data.storedCapacity(version)).containsExactly(
                "2027-04 T1 9000.0000", "2027-04 T2 4000.0000", "2027-04 T3 4321.0000");
    }

    @Test
    @DisplayName("INV-D3 배정이 모두 사라진 (월, 항로)의 CAP_CEU는 0이 되고 요청에 없는 월은 그대로다")
    void writesZeroForATradeWhoseAssignmentsAreGoneAndKeepsOtherMonths() {
        exampleByHand();
        deployment.replace(version, List.of(input("2027-05", "9000011", "T2", "2.00")), ACTOR);

        deployment.replace(version, List.of(input(APRIL, "9000011", "T1", "0.50")), ACTOR);

        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 0.50 3000.0000 MANUAL",
                "2027-05 9000011 T2 2.00 12000.0000 MANUAL");
        assertThat(data.storedCapacity(version)).containsExactly(
                "2027-04 T1 3000.0000", "2027-04 T2 0.0000", "2027-05 T2 12000.0000");

        // Zero voyages store nothing and empty the month.
        deployment.replace(version, List.of(input(APRIL, "9000011", "T1", "0")), ACTOR);

        assertThat(data.storedDeployment(version)).containsExactly("2027-05 9000011 T2 2.00 12000.0000 MANUAL");
        assertThat(data.storedCapacity(version)).containsExactly(
                "2027-04 T1 0.0000", "2027-04 T2 0.0000", "2027-05 T2 12000.0000");
    }

    @Test
    void listsTheDeploymentByMonthVesselAndTrade() {
        deployment.replace(version, List.of(input("2027-05", "9000011", "T2", "2")), ACTOR);
        exampleByHand();

        assertThat(deployment.list(version, null)).extracting(
                        a -> a.period() + " " + a.vesselImoNumber() + " " + a.tradeCode() + " " + a.source())
                .containsExactly("2027-04 9000011 T1 MANUAL", "2027-04 9000012 T1 MANUAL", "2027-04 9000012 T2 MANUAL",
                        "2027-05 9000011 T2 MANUAL");
        assertThat(deployment.list(version, Period.parse("2027-05"))).hasSize(1);
        assertThat(deployment.list(version, Period.parse("2027-06"))).isEmpty();
    }

    @Test
    void reportsEveryProblemOfEveryLineAndSavesNothing() {
        trades.create(new NewTrade("T9", "No duration", "KOREA", "EUROPE", null));
        trades.create(new NewTrade("T8", "Inactive", "KOREA", "EUROPE", 10));
        data.deactivateTrade("T8");
        data.deactivateVessel("9000012");

        ValidationFailedException failure = catchThrowableOfType(ValidationFailedException.class,
                () -> deployment.replace(version, List.of(
                        input("2028-01", "9000011", "T1", "0.10"),
                        input(APRIL, "1234567", "T1", "0.10"),
                        input(APRIL, "9000012", "T1", "0.10"),
                        input(APRIL, "9000011", "NOPE", "0.10"),
                        input(APRIL, "9000011", "T9", "0.10"),
                        input(APRIL, "9000011", "T8", "0.10"),
                        input(APRIL, "9000011", "T1", "0.105"),
                        input(APRIL, "9000011", "T2", "-1"),
                        input("2027-05", "9000011", "T2", "10000"),
                        input("2027-06", "9000011", "T2", "0.10"),
                        input("2027-06", "9000011", "T2", "0.20")), ACTOR));

        assertThat(failure.errors()).containsExactly(
                Violation.at("assignments[0].period", "must be in fiscal year 2027"),
                Violation.at("assignments[1].vesselImoNumber", "Unknown vessel"),
                Violation.at("assignments[2].vesselImoNumber", "Vessel 9000012 is inactive"),
                Violation.at("assignments[3].tradeCode", "Unknown trade"),
                Violation.at("assignments[4].tradeCode", "Trade T9 has no round-voyage days and cannot be deployed"),
                Violation.at("assignments[5].tradeCode", "Trade T8 is inactive"),
                Violation.at("assignments[6].voyages", "must have at most 2 decimals"),
                Violation.at("assignments[7].voyages", "must not be negative"),
                Violation.at("assignments[8].voyages", "must be less than 10000"),
                Violation.at("assignments[10]", "repeats assignments[9]"));
        assertThat(data.storedDeployment(version)).isEmpty();
        assertThat(data.storedCapacity(version)).isEmpty();
    }

    // INV-P8

    @Test
    @DisplayName("INV-P8 버전을 복사하면 배선 계획과 CAP_CEU도 원본과 같다")
    void copiesTheDeploymentPlanWithTheVersion() {
        exampleByHand();
        planVersions.putLines(version, List.of(quantity("2027-05", "T2", "VOL_CEU", "10000")), ACTOR);
        JobView job = awaiter.awaitTermination(
                deployment.startOptimization(version, List.of(Period.parse("2027-05")), ACTOR).id());
        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.storedDeployment(version)).contains("2027-05 9000011 T2 1.66 9960.0000 OPTIMIZER");
        planVersions.confirm(version, ACTOR);

        PlanVersionView copy = planVersions.create(
                new NewPlanVersion("FY2027-FC-Q2", PlanVersionType.FORECAST, 2027, version, null, null), "copier");

        assertThat(data.storedDeployment(copy.id())).isEqualTo(data.storedDeployment(version)).hasSize(4);
        assertThat(data.storedCapacity(copy.id())).isEqualTo(data.storedCapacity(version)).hasSize(3);
        assertThat(deployment.list(copy.id(), null)).usingRecursiveFieldByFieldElementComparator()
                .isEqualTo(deployment.list(version, null));
        assertThat(jdbc.sql("select distinct updated_by from deployment_assignment where plan_version_id = :id")
                .param("id", copy.id()).query(String.class).list()).containsExactly("copier");

        // The copy is a draft of its own.
        deployment.replace(copy.id(), List.of(input(APRIL, "9000011", "T2", "1")), ACTOR);
        assertThat(data.storedDeployment(version)).hasSize(4);
    }

    @Test
    @DisplayName("INV-P8 배선 계획이 없는 버전의 복사본도 배선 계획이 없다")
    void copiesAVersionWithoutDeployment() {
        PlanVersionView copy = planVersions.create(
                new NewPlanVersion("FY2027-BUDGET-V2", PlanVersionType.BUDGET, 2027, version, null, null), "copier");

        assertThat(data.storedDeployment(copy.id())).isEmpty();
    }

    @Test
    void deletingADraftVersionDeletesItsDeployment() {
        exampleByHand();

        planVersions.delete(version, ACTOR);

        assertThat(count("deployment_assignment")).isZero();
    }

    // The problem

    @Test
    void buildsTheProblemFromThePlanAndTheActiveFleet() {
        trades.create(new NewTrade("T9", "No duration", "KOREA", "EUROPE", null));
        planVersions.putLines(version, List.of(quantity(APRIL, "T9", "VOL_CEU", "500")), ACTOR);
        vessels.create(new NewVessel("9000013", "Retired", 7000, Ownership.OWNED));
        data.deactivateVessel("9000013");

        DeploymentProblem problem = transactional(() -> problems.build(
                planVersions.findById(version).orElseThrow(), List.of(Period.parse(APRIL), Period.parse("2027-05"))));

        assertThat(problem.periods()).extracting(p -> p.period() + " " + p.days())
                .containsExactly("2027-04 30", "2027-05 31");
        assertThat(problem.vessels()).extracting(v -> v.imoNumber() + " " + v.capacityCeu())
                .containsExactly("9000011 6000", "9000012 5000");
        assertThat(problem.trades()).extracting(t -> t.code() + " " + t.roundVoyageDays())
                .containsExactly("T1 30", "T2 15");
        assertThat(problem.demand()).extracting(d -> d.period() + " " + d.tradeCode() + " "
                        + d.volumeCeu().toPlainString() + " " + d.marginPerCeu().amount().toPlainString())
                .containsExactly("2027-04 T1 9000.0000 500.00", "2027-04 T2 8000.0000 300.00");
    }

    @Test
    void aMissingFxRateRefusesTheOptimizationBeforeAJobStarts() {
        planVersions.putLines(version, List.of(
                amount(APRIL, "T1", "COST_CANAL", "1000", "EUR"),
                amount(APRIL, "T1", "COST_PORT", "1000", "JPY"),
                amount("2027-05", "T2", "REV_FREIGHT", "1000", "EUR"),
                quantity("2027-05", "T2", "VOL_CEU", "100"),
                // No VOL_CEU for T1 in May: its lines need no rate.
                amount("2027-05", "T1", "REV_FREIGHT", "1000", "CHF")), ACTOR);

        FxRateMissingException failure = catchThrowableOfType(FxRateMissingException.class,
                () -> deployment.startOptimization(version, List.of(Period.parse("2027-05"), Period.parse(APRIL)),
                        ACTOR));

        assertThat(failure.errors()).extracting(Violation::message).containsExactly(
                "No FX rate for EUR in 2027-04", "No FX rate for JPY in 2027-04", "No FX rate for EUR in 2027-05");
        assertThat(count("job")).isZero();
    }

    @Test
    void checksTheRequestedPeriods() {
        assertThat(catchThrowableOfType(ValidationFailedException.class,
                () -> deployment.startOptimization(version, List.of(), ACTOR)).errors())
                .containsExactly(Violation.at("periods", "must contain at least one period"));
        List<Period> thirteen = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            thirteen.add(Period.of(2027, 1));
        }
        assertThat(catchThrowableOfType(ValidationFailedException.class,
                () -> deployment.startOptimization(version, thirteen, ACTOR)).errors())
                .containsExactly(Violation.at("periods", "must contain at most 12 periods"));
        assertThat(catchThrowableOfType(ValidationFailedException.class,
                () -> deployment.startOptimization(version,
                        List.of(Period.parse(APRIL), Period.parse("2026-12"), Period.parse(APRIL)), ACTOR)).errors())
                .containsExactly(Violation.at("periods[1]", "must be in fiscal year 2027"),
                        Violation.at("periods[2]", "repeats periods[0]"));
        assertThat(count("job")).isZero();
    }

    // Optimization jobs

    @Test
    void theConfiguredOptimizerIsTheBaselineHeuristicAndTheOnlyOne() {
        assertThat(context.getBeansOfType(DeploymentOptimizer.class)).hasSize(1)
                .allSatisfy((_, bean) -> assertThat(bean).isInstanceOf(GreedyDeploymentOptimizer.class));
    }

    @Test
    void anOptimizationReplacesTheRequestedMonthsAndRewritesCapacity() {
        deployment.replace(version, List.of(input(APRIL, "9000011", "T2", "1.00"),
                input("2027-05", "9000011", "T2", "1.00")), ACTOR);

        JobView job = awaiter.awaitTermination(
                deployment.startOptimization(version, List.of(Period.parse(APRIL)), "optimizer-user").id());

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(((Number) job.result().get("planVersionId")).longValue()).isEqualTo(version);
        assertThat(job.result()).containsEntry("periods", List.of(APRIL))
                .containsEntry("objective", "5700000.00");
        assertThat(((Number) job.result().get("assignments")).intValue()).isEqualTo(3);
        assertThat(data.storedDeployment(version)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.0000 OPTIMIZER",
                "2027-04 9000012 T1 0.60 3000.0000 OPTIMIZER",
                "2027-04 9000012 T2 0.80 4000.0000 OPTIMIZER",
                "2027-05 9000011 T2 1.00 6000.0000 MANUAL");
        assertThat(data.storedCapacity(version)).containsExactly(
                "2027-04 T1 9000.0000", "2027-04 T2 4000.0000", "2027-05 T2 6000.0000");
        assertThat(jdbc.sql("select distinct updated_by from deployment_assignment where source = 'OPTIMIZER'")
                .query(String.class).list()).containsExactly("optimizer-user");
    }

    @Test
    void anEmptySolutionEmptiesTheRequestedMonths() {
        exampleByHand();

        JobView job = run(problem -> new DeploymentSolution(List.of(), Money.usd("0")), APRIL);

        assertThat(job.status()).isEqualTo(JobStatus.SUCCEEDED);
        assertThat(data.storedDeployment(version)).isEmpty();
        assertThat(data.storedCapacity(version)).containsExactly("2027-04 T1 0.0000", "2027-04 T2 0.0000");
        assertThat(job.result()).containsEntry("objective", "0.00");
    }

    @Test
    @DisplayName("INV-D1 최적화 결과가 일수를 넘으면 저장하지 않고 작업이 FAILED다")
    void refusesAnOptimizerResultThatBreaksTheDaysRule() {
        exampleByHand();
        List<String> before = data.storedDeployment(version);
        List<String> capacityBefore = data.storedCapacity(version);

        JobView job = run(problem -> solution(
                assignment(APRIL, "9000011", "T1", "1.00"),
                assignment(APRIL, "9000011", "T2", "0.10")), APRIL);

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorMessage()).isEqualTo("Optimizer result rejected: "
                + "assignments[0].voyages: INV-D1: vessel 9000011 would sail 31.50 days in 2027-04, which has 30 days; "
                + "assignments[1].voyages: INV-D1: vessel 9000011 would sail 31.50 days in 2027-04, which has 30 days");
        assertThat(data.storedDeployment(version)).isEqualTo(before);
        assertThat(data.storedCapacity(version)).isEqualTo(capacityBefore);
    }

    @Test
    void refusesAnOptimizerResultOutsideTheProblemWithoutRepeatingItsValues() {
        exampleByHand();
        List<String> before = data.storedDeployment(version);

        JobView job = run(problem -> solution(
                assignment("2027-05", "9000011", "T1", "0.10"),
                assignment(APRIL, "9999999", "T1", "0.10"),
                assignment(APRIL, "9000011", "SECRET-CODE", "0.10"),
                assignment(APRIL, "9000011", "T1", "0"),
                assignment(APRIL, "9000012", "T1", "0.123"),
                assignment(APRIL, "9000012", "T2", "0.10"),
                assignment(APRIL, "9000012", "T2", "0.20")), APRIL);

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorMessage()).isEqualTo("Optimizer result rejected: "
                + "assignments[0].period: is not a requested period; "
                + "assignments[1].vesselImoNumber: Unknown vessel; "
                + "assignments[2].tradeCode: Unknown trade; "
                + "assignments[3].voyages: must be greater than 0; "
                + "assignments[4].voyages: must have at most 2 decimals; "
                + "assignments[6]: repeats assignments[5]");
        assertThat(job.errorMessage()).doesNotContain("9999999", "SECRET-CODE");
        assertThat(data.storedDeployment(version)).isEqualTo(before);
    }

    @Test
    void anOptimizerFailureEndsTheJobWithItsVisibleMessageOnly() {
        JobView visible = run(problem -> {
            throw new VisibleFailure("Optimizer call failed after 1 attempt(s): 503 Service Unavailable");
        }, APRIL);
        JobView hidden = run(problem -> {
            throw new IllegalStateException("jdbc:postgresql://db.internal/secret");
        }, APRIL);

        assertThat(visible.errorMessage()).isEqualTo("Optimizer call failed after 1 attempt(s): 503 Service Unavailable");
        assertThat(hidden.errorMessage()).isEqualTo("unexpected error (IllegalStateException), see the server log");
        assertThat(data.storedDeployment(version)).isEmpty();
    }

    @Test
    void aVersionConfirmedWhileTheOptimizerRunsIsNotChanged() {
        exampleByHand();
        List<String> before = data.storedDeployment(version);
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        JobView started = deployment.startOptimization(version, List.of(Period.parse(APRIL)), ACTOR, problem -> {
            called.countDown();
            await(release);
            return new GreedyDeploymentOptimizer().optimize(problem);
        });
        await(called);
        planVersions.confirm(version, "confirmer");
        release.countDown();
        JobView job = awaiter.awaitTermination(started.id());

        assertThat(job.status()).isEqualTo(JobStatus.FAILED);
        assertThat(job.errorMessage())
                .isEqualTo("Plan version FY2027-BUDGET-V1 is CONFIRMED. Copy it to a new version to make changes.");
        assertThat(data.storedDeployment(version)).isEqualTo(before);
    }

    private JobView run(DeploymentOptimizer optimizer, String... periods) {
        List<Period> months = java.util.Arrays.stream(periods).map(Period::parse).toList();
        return awaiter.awaitTermination(deployment.startOptimization(version, months, ACTOR, optimizer).id());
    }

    /** The documented example entered by hand: T1 9000 CEU and T2 4000 CEU in April. */
    private void exampleByHand() {
        deployment.replace(version, List.of(
                input(APRIL, "9000011", "T1", "1.00"),
                input(APRIL, "9000012", "T1", "0.60"),
                input(APRIL, "9000012", "T2", "0.80")), ACTOR);
    }

    private <T> T transactional(java.util.function.Supplier<T> work) {
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        return readOnly.execute(_ -> work.get());
    }

    private long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    static AssignmentInput input(String period, String vessel, String trade, String voyages) {
        return new AssignmentInput(Period.parse(period), vessel, trade, new BigDecimal(voyages));
    }

    static DeploymentSolution.Assignment assignment(String period, String vessel, String trade, String voyages) {
        return new DeploymentSolution.Assignment(Period.parse(period), vessel, trade, new BigDecimal(voyages));
    }

    static DeploymentSolution solution(DeploymentSolution.Assignment... assignments) {
        return new DeploymentSolution(List.of(assignments), Money.usd("1"));
    }

    private void awaitBlockedOnALock() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (jdbc.sql("""
                        select count(*) from pg_stat_activity
                        where datname = current_database() and wait_event_type = 'Lock'
                        """).query(Long.class).single() == 0) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("No session started waiting on a lock");
            }
            Thread.sleep(10);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Not released in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    static final class VisibleFailure extends RuntimeException implements UserVisibleMessage {

        VisibleFailure(String message) {
            super(message);
        }
    }
}
