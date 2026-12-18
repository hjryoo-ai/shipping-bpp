package com.example.bpp.deployment;

/**
 * Computes a deployment plan: voyages per (month, vessel, trade) that maximize
 * {@code Σ marginPerCeu × min(demand, supplied capacity)} under INV-D1 ({@code docs/02-domain-model.md}
 * section 7).
 *
 * <p>Exactly one implementation is a bean, chosen by {@code bpp.deployment.optimizer.mode}: the baseline
 * heuristic of this module ({@code greedy}, the default) or the HTTP adapter of the integration module
 * ({@code http}).
 *
 * <p>The result is not trusted: before anything is saved, the deployment module checks every assignment
 * against the problem (requested month, known vessel and trade, positive voyages with at most 2 decimals,
 * no key twice) and INV-D1. An implementation that cannot answer throws; an exception that implements
 * {@link com.example.bpp.platform.UserVisibleMessage} becomes the job's {@code errorMessage}.
 */
public interface DeploymentOptimizer {

    DeploymentSolution optimize(DeploymentProblem problem);
}
