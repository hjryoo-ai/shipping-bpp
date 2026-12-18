package com.example.bpp.deployment.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.DeploymentSolution;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The baseline heuristic without a database ({@code docs/06-testing.md} section 3, "배선 기준 휴리스틱 예시"). */
class GreedyDeploymentOptimizerTests {

    static final Period APRIL = Period.of(2027, 4);

    final GreedyDeploymentOptimizer optimizer = new GreedyDeploymentOptimizer();

    @Test
    @DisplayName("기준 휴리스틱이 문서의 예시대로 배정 3줄과 목적 함수 5,700,000.00을 낸다")
    void solvesTheDocumentedExample() {
        DeploymentProblem problem = new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(vessel("9000011", 6000), vessel("9000012", 5000)),
                List.of(trade("T1", 30), trade("T2", 15)),
                List.of(demand(APRIL, "T1", "9000", "500.00"), demand(APRIL, "T2", "8000", "300.00")));

        DeploymentSolution solution = optimizer.optimize(problem);

        assertThat(lines(problem, solution)).containsExactly(
                "2027-04 9000011 T1 1.00 6000.00",
                "2027-04 9000012 T1 0.60 3000.00",
                "2027-04 9000012 T2 0.80 4000.00");
        assertThat(solution.objective().amount().toPlainString()).isEqualTo("5700000.00");
        assertThat(DeploymentObjective.evaluate(problem, solution.assignments()).amount().toPlainString())
                .isEqualTo("5700000.00");
        // Both vessels use all 30 days of April (INV-D1 holds with equality).
        assertThat(daysUsed(problem, solution)).containsEntry("9000011", "30.00").containsEntry("9000012", "30.00");
    }

    @Test
    void ordersTradesWithTheSameMarginByCode() {
        // Same margin: T-A before T-B, so the only vessel serves T-A first.
        DeploymentProblem problem = new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(vessel("9000011", 1000)),
                List.of(trade("T-B", 10), trade("T-A", 10)),
                List.of(demand(APRIL, "T-B", "2000", "100.00"), demand(APRIL, "T-A", "2000", "100.00")));

        assertThat(lines(problem, optimizer.optimize(problem))).containsExactly(
                "2027-04 9000011 T-A 2.00 2000.00",
                "2027-04 9000011 T-B 1.00 1000.00");
    }

    @Test
    void ordersVesselsWithTheSameCapacityByImoNumber() {
        DeploymentProblem problem = new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(vessel("9000013", 5000), vessel("9000012", 5000), vessel("9000011", 4000)),
                List.of(trade("T1", 30)),
                List.of(demand(APRIL, "T1", "7000", "10.00")));

        assertThat(lines(problem, optimizer.optimize(problem))).containsExactly(
                "2027-04 9000012 T1 1.00 5000.00",
                "2027-04 9000013 T1 0.40 2000.00");
    }

    @Test
    void roundsVoyagesDownToTwoDecimals() {
        // 2000 ÷ 3000 = 0.666…: HALF_UP would give 0.67 and over-supply; the heuristic takes 0.66.
        // 10 days ÷ 3 = 3.333… gives 3.33 for the second trade.
        DeploymentProblem problem = new DeploymentProblem(
                List.of(new DeploymentProblem.PeriodDays(APRIL, 30)),
                List.of(vessel("9000011", 3000)),
                List.of(trade("T1", 30), trade("T2", 3)),
                List.of(demand(APRIL, "T1", "2000", "50.00"), demand(APRIL, "T2", "100000", "10.00")));

        DeploymentSolution solution = optimizer.optimize(problem);

        assertThat(lines(problem, solution)).containsExactly(
                "2027-04 9000011 T1 0.66 1980.00",
                "2027-04 9000011 T2 3.40 10200.00");
        // T1: 0.66 × 30 = 19.8 days, 10.2 days left; 10.2 ÷ 3 = 3.4. Total 30.00 days.
        assertThat(daysUsed(problem, solution)).containsEntry("9000011", "30.00");
    }

    @Test
    void floorsTheDaysRatioToo() {
        DeploymentProblem problem = new DeploymentProblem(
                List.of(new DeploymentProblem.PeriodDays(APRIL, 10)),
                List.of(vessel("9000011", 100)),
                List.of(trade("T1", 3)),
                List.of(demand(APRIL, "T1", "100000", "1.00")));

        assertThat(lines(problem, optimizer.optimize(problem))).containsExactly("2027-04 9000011 T1 3.33 333.00");
    }

    @Test
    void skipsAVesselWhoseVoyagesRoundDownToZero() {
        // 9000011 has 0.2 days left after T1, too few for one hundredth of a 30-day voyage on T2.
        DeploymentProblem problem = new DeploymentProblem(
                List.of(new DeploymentProblem.PeriodDays(APRIL, 30)),
                List.of(vessel("9000011", 1000), vessel("9000012", 500)),
                List.of(trade("T1", 1), trade("T2", 30)),
                List.of(demand(APRIL, "T1", "29800", "9.00"), demand(APRIL, "T2", "250", "1.00")));

        assertThat(lines(problem, optimizer.optimize(problem))).containsExactly(
                "2027-04 9000011 T1 29.80 29800.00",
                "2027-04 9000012 T2 0.50 250.00");
    }

    @Test
    void plansEachMonthOnItsOwnWithItsOwnDays() {
        Period february = Period.of(2027, 2);
        DeploymentProblem problem = new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(february), DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(vessel("9000011", 1000)),
                List.of(trade("T1", 10)),
                List.of(demand(february, "T1", "100000", "1.00"), demand(APRIL, "T1", "100000", "1.00")));

        assertThat(lines(problem, optimizer.optimize(problem))).containsExactly(
                "2027-02 9000011 T1 2.80 2800.00",
                "2027-04 9000011 T1 3.00 3000.00");
    }

    @Test
    void leavesATradeWithANegativeMarginOutAndSpendsTheVesselOnTheOthers() {
        // T1 (100.00) takes 15 days and T0 (0.00) 7.5 of the 30. Without the exclusion T-NEG (-1.00), sorted
        // last, would take the 7.5 days left (0.50 voyages, objective 99,500.00). With it they stay unused.
        DeploymentProblem problem = new DeploymentProblem(
                List.of(new DeploymentProblem.PeriodDays(APRIL, 30)),
                List.of(vessel("9000011", 1000)),
                List.of(trade("T1", 15), trade("T-NEG", 15), trade("T0", 15)),
                List.of(demand(APRIL, "T1", "1000", "100.00"),
                        demand(APRIL, "T-NEG", "100000", "-1.00"),
                        demand(APRIL, "T0", "500", "0.00")));

        DeploymentSolution solution = optimizer.optimize(problem);

        assertThat(lines(problem, solution)).containsExactly(
                "2027-04 9000011 T1 1.00 1000.00",
                "2027-04 9000011 T0 0.50 500.00");
        assertThat(solution.objective().amount().toPlainString()).isEqualTo("100000.00");
    }

    @Test
    void neverAssignsATradeWithANegativeMarginEvenWithDaysLeft() {
        // The vessel has all 30 days free; a negative margin per CEU only lowers the objective.
        DeploymentProblem problem = new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(vessel("9000011", 1000), vessel("9000012", 500)),
                List.of(trade("T1", 10)),
                List.of(demand(APRIL, "T1", "5000", "-0.01")));

        DeploymentSolution solution = optimizer.optimize(problem);

        assertThat(solution.assignments()).isEmpty();
        assertThat(solution.objective().amount().toPlainString()).isEqualTo("0.00");
    }

    @Test
    void stillAssignsATradeWithAZeroMargin() {
        DeploymentProblem problem = new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(vessel("9000011", 1000)),
                List.of(trade("T1", 10)),
                List.of(demand(APRIL, "T1", "1500", "0.00")));

        DeploymentSolution solution = optimizer.optimize(problem);

        assertThat(lines(problem, solution)).containsExactly("2027-04 9000011 T1 1.50 1500.00");
        assertThat(solution.objective().amount().toPlainString()).isEqualTo("0.00");
    }

    @Test
    void givesAnEmptySolutionWithoutDemand() {
        DeploymentProblem problem = new DeploymentProblem(
                List.of(DeploymentProblem.PeriodDays.of(APRIL)),
                List.of(vessel("9000011", 1000)),
                List.of(trade("T1", 10)),
                List.of(demand(APRIL, "T1", "0", "0.00")));

        DeploymentSolution solution = optimizer.optimize(problem);

        assertThat(solution.assignments()).isEmpty();
        assertThat(solution.objective().amount().toPlainString()).isEqualTo("0.00");
    }

    static DeploymentProblem.Vessel vessel(String imoNumber, int capacityCeu) {
        return new DeploymentProblem.Vessel(imoNumber, capacityCeu);
    }

    static DeploymentProblem.Trade trade(String code, int roundVoyageDays) {
        return new DeploymentProblem.Trade(code, roundVoyageDays);
    }

    static DeploymentProblem.Demand demand(Period period, String trade, String volume, String margin) {
        return new DeploymentProblem.Demand(period, trade, new BigDecimal(volume), Money.usd(margin));
    }

    /** {@code yyyy-MM vessel trade voyages capacity}, capacity as voyages × vessel capacity with 2 decimals. */
    static List<String> lines(DeploymentProblem problem, DeploymentSolution solution) {
        Map<String, DeploymentProblem.Vessel> vessels = problem.vessels().stream()
                .collect(Collectors.toMap(DeploymentProblem.Vessel::imoNumber, Function.identity()));
        return solution.assignments().stream()
                .map(a -> a.period() + " " + a.vesselImoNumber() + " " + a.tradeCode() + " "
                        + a.voyages().toPlainString() + " "
                        + a.voyages().multiply(BigDecimal.valueOf(vessels.get(a.vesselImoNumber()).capacityCeu()))
                                .toPlainString())
                .toList();
    }

    static Map<String, String> daysUsed(DeploymentProblem problem, DeploymentSolution solution) {
        Map<String, Integer> roundVoyageDays = problem.trades().stream()
                .collect(Collectors.toMap(DeploymentProblem.Trade::code, DeploymentProblem.Trade::roundVoyageDays));
        return solution.assignments().stream().collect(Collectors.groupingBy(
                DeploymentSolution.Assignment::vesselImoNumber,
                Collectors.collectingAndThen(
                        Collectors.reducing(BigDecimal.ZERO,
                                a -> a.voyages().multiply(BigDecimal.valueOf(roundVoyageDays.get(a.tradeCode()))),
                                BigDecimal::add),
                        BigDecimal::toPlainString)));
    }
}
