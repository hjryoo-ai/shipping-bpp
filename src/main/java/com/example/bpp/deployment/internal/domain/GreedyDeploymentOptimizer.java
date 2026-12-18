package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.DeploymentSolution;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The baseline heuristic of {@code docs/02-domain-model.md} section 7, step by step. Deterministic, not
 * optimal.
 *
 * <ol>
 *   <li>Each month on its own.
 *   <li>Trades with a negative margin per CEU are left out: serving them lowers the objective. The rest by
 *       margin per CEU, highest first; ties by trade code. A zero margin stays in.
 *   <li>For each trade, vessels by capacity, largest first; ties by IMO number.
 *   <li>Voyages = {@code min(days left ÷ roundVoyageDays, demand left ÷ capacityCeu)} rounded <em>down</em>
 *       to 2 decimals; zero skips the vessel.
 *   <li>Days left and demand left shrink; a trade whose demand is met hands over to the next.
 * </ol>
 *
 * <p>The bean when {@code bpp.deployment.optimizer.mode} is {@code greedy} or not set.
 */
@Component
@ConditionalOnProperty(prefix = "bpp.deployment.optimizer", name = "mode", havingValue = "greedy", matchIfMissing = true)
class GreedyDeploymentOptimizer implements DeploymentOptimizer {

    private static final int VOYAGES_SCALE = 2;

    @Override
    public DeploymentSolution optimize(DeploymentProblem problem) {
        Map<String, DeploymentProblem.Trade> tradesByCode = new HashMap<>();
        for (DeploymentProblem.Trade trade : problem.trades()) {
            tradesByCode.put(trade.code(), trade);
        }
        List<DeploymentProblem.Vessel> vessels = problem.vessels().stream()
                .sorted(Comparator.comparingInt(DeploymentProblem.Vessel::capacityCeu).reversed()
                        .thenComparing(DeploymentProblem.Vessel::imoNumber))
                .toList();
        List<DeploymentSolution.Assignment> assignments = new ArrayList<>();
        for (DeploymentProblem.PeriodDays month : problem.periods()) {
            Map<String, BigDecimal> daysLeft = new HashMap<>();
            for (DeploymentProblem.Vessel vessel : vessels) {
                daysLeft.put(vessel.imoNumber(), BigDecimal.valueOf(month.days()));
            }
            List<DeploymentProblem.Demand> demands = problem.demand().stream()
                    .filter(demand -> demand.period().equals(month.period()))
                    .filter(demand -> tradesByCode.containsKey(demand.tradeCode()))
                    .filter(demand -> demand.marginPerCeu().amount().signum() >= 0)
                    .sorted(Comparator.comparing((DeploymentProblem.Demand demand) -> demand.marginPerCeu().amount())
                            .reversed()
                            .thenComparing(DeploymentProblem.Demand::tradeCode))
                    .toList();
            for (DeploymentProblem.Demand demand : demands) {
                BigDecimal roundVoyageDays = BigDecimal.valueOf(tradesByCode.get(demand.tradeCode()).roundVoyageDays());
                BigDecimal demandLeft = demand.volumeCeu();
                for (DeploymentProblem.Vessel vessel : vessels) {
                    if (demandLeft.signum() <= 0) {
                        break;
                    }
                    BigDecimal capacity = BigDecimal.valueOf(vessel.capacityCeu());
                    BigDecimal days = daysLeft.get(vessel.imoNumber());
                    // Step 4 rounds down; both ratios are non-negative, so flooring each and taking the smaller
                    // equals flooring the smaller.
                    BigDecimal voyages = days.divide(roundVoyageDays, VOYAGES_SCALE, RoundingMode.FLOOR)
                            .min(demandLeft.divide(capacity, VOYAGES_SCALE, RoundingMode.FLOOR));
                    if (voyages.signum() <= 0) {
                        continue;
                    }
                    assignments.add(new DeploymentSolution.Assignment(
                            month.period(), vessel.imoNumber(), demand.tradeCode(), voyages));
                    daysLeft.put(vessel.imoNumber(), days.subtract(voyages.multiply(roundVoyageDays)));
                    demandLeft = demandLeft.subtract(voyages.multiply(capacity));
                }
            }
        }
        return new DeploymentSolution(assignments, DeploymentObjective.evaluate(problem, assignments));
    }
}
