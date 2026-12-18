package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.DeploymentSolution;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The objective of {@code docs/02-domain-model.md} section 7: per (month, trade) with demand,
 * {@code marginPerCeu × min(demand, Σ voyages × capacityCeu)} as USD with 2 decimals {@code HALF_UP}, then
 * summed. Assignments that name a vessel outside the problem add no capacity.
 */
final class DeploymentObjective {

    private DeploymentObjective() {}

    static Money evaluate(DeploymentProblem problem, List<DeploymentSolution.Assignment> assignments) {
        Map<String, BigDecimal> capacityByVessel = new HashMap<>();
        for (DeploymentProblem.Vessel vessel : problem.vessels()) {
            capacityByVessel.put(vessel.imoNumber(), BigDecimal.valueOf(vessel.capacityCeu()));
        }
        Map<String, BigDecimal> supply = new HashMap<>();
        for (DeploymentSolution.Assignment assignment : assignments) {
            BigDecimal capacity = capacityByVessel.get(assignment.vesselImoNumber());
            if (capacity == null || assignment.voyages() == null) {
                continue;
            }
            supply.merge(key(assignment.period(), assignment.tradeCode()), assignment.voyages().multiply(capacity),
                    BigDecimal::add);
        }
        List<Money> terms = new ArrayList<>();
        for (DeploymentProblem.Demand demand : problem.demand()) {
            BigDecimal supplied = supply.getOrDefault(key(demand.period(), demand.tradeCode()), BigDecimal.ZERO);
            BigDecimal served = demand.volumeCeu().min(supplied);
            terms.add(Money.usd(demand.marginPerCeu().amount().multiply(served)));
        }
        return Money.sum(Money.USD, terms);
    }

    private static String key(Period period, String tradeCode) {
        return period + "/" + tradeCode;
    }
}
