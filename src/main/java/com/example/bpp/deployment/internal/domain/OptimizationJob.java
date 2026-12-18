package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.DeploymentSolution;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobContext;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.Violation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The body of an {@code OPTIMIZE_DEPLOYMENT} job ({@code docs/02-domain-model.md} section 7). Calls the
 * optimizer outside any transaction, then in one transaction: locks the version (INV-D2), checks the result
 * whoever produced it (INV-D1 and the rules of {@link AssignmentChecks}), replaces the requested months
 * with source {@code OPTIMIZER} and rewrites {@code CAP_CEU} (INV-D3). A rejected result saves nothing.
 *
 * <p>Exceptions are not wrapped: a domain exception or a {@code UserVisibleMessage} of the optimizer is the
 * job's {@code errorMessage} as it is.
 */
@Component
class OptimizationJob {

    private static final Logger log = LoggerFactory.getLogger(OptimizationJob.class);

    private final PlanVersions planVersions;
    private final Vessels vessels;
    private final Trades trades;
    private final DeploymentPlanWriter writer;
    private final TransactionTemplate transaction;

    OptimizationJob(PlanVersions planVersions, Vessels vessels, Trades trades, DeploymentPlanWriter writer,
            PlatformTransactionManager transactionManager) {
        this.planVersions = planVersions;
        this.vessels = vessels;
        this.trades = trades;
        this.writer = writer;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * @return {@code planVersionId}, {@code periods}, {@code assignments} (stored rows) and {@code objective}
     *     (USD, recomputed from the stored assignments)
     * @throws OptimizerResultRejectedException when the result breaks a rule; nothing is saved
     */
    Map<String, Object> run(JobContext job, long planVersionId, DeploymentProblem problem, DeploymentOptimizer optimizer) {
        DeploymentSolution solution = optimizer.optimize(problem);
        if (solution == null) {
            throw new OptimizerResultRejectedException(List.of(Violation.of("the optimizer returned no result")));
        }
        log.info("Optimizer returned {} assignment(s) for plan version {}, reported objective {}",
                solution.assignments().size(), planVersionId, solution.objective());
        return transaction.execute(_ -> save(job, planVersionId, problem, solution));
    }

    private Map<String, Object> save(JobContext job, long planVersionId, DeploymentProblem problem,
            DeploymentSolution solution) {
        planVersions.lockDraft(planVersionId);
        List<AssignmentChecks.Candidate> candidates = solution.assignments().stream()
                .map(a -> new AssignmentChecks.Candidate(a.period(), a.vesselImoNumber(), a.tradeCode(), a.voyages()))
                .toList();
        AssignmentChecks.Outcome outcome = AssignmentChecks.check(candidates,
                AssignmentChecks.Rules.forSolution(problem, vessels.list(), trades.list()));
        if (!outcome.isValid()) {
            throw new OptimizerResultRejectedException(outcome.violations());
        }
        List<Period> periods = problem.periods().stream().map(DeploymentProblem.PeriodDays::period).toList();
        int stored = writer.replace(planVersionId, periods, outcome.assignments(), DeploymentSource.OPTIMIZER,
                job.requestedBy());
        Money objective = DeploymentObjective.evaluate(problem, solution.assignments());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planVersionId", planVersionId);
        result.put("periods", periods.stream().map(Period::toString).toList());
        result.put("assignments", stored);
        result.put("objective", objective.amount().toPlainString());
        log.info("Saved {} optimized assignment(s) for plan version {} in {}, objective {}", stored, planVersionId,
                periods, objective);
        return result;
    }
}
