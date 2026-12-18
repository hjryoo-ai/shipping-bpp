package com.example.bpp.deployment;

import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * The output of a {@link DeploymentOptimizer}. Checked before it is saved; see {@link DeploymentOptimizer}.
 *
 * @param assignments voyages per (month, vessel, trade); a requested month without assignments is left
 *     without deployment when saved
 * @param objective the value the optimizer reports, in USD; only logged, the deployment module computes
 *     its own from the saved assignments
 */
public record DeploymentSolution(List<Assignment> assignments, Money objective) {

    public DeploymentSolution {
        assignments = List.copyOf(assignments);
        Objects.requireNonNull(objective, "objective");
    }

    /**
     * One decision of the optimizer. Components may be anything the optimizer sent; nothing is checked here.
     *
     * @param voyages round voyages of the vessel on the trade in the month
     */
    public record Assignment(Period period, String vesselImoNumber, String tradeCode, BigDecimal voyages) {}
}
