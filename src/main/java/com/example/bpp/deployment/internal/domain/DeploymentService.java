package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.DeploymentOptimizer;
import com.example.bpp.deployment.DeploymentProblem;
import com.example.bpp.deployment.internal.persistence.DeploymentAssignmentRepository;
import com.example.bpp.deployment.internal.persistence.DeploymentAssignmentRepository.AssignmentRow;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.VesselView;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.PlanVersionNotDraftException;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code getDeployment}, {@code putDeployment} and {@code optimizeDeployment}
 * ({@code docs/02-domain-model.md} section 7, "구현 결정 (M6)").
 */
@Service
public class DeploymentService {

    static final int MAX_OPTIMIZED_PERIODS = 12;

    private final PlanVersions planVersions;
    private final Vessels vessels;
    private final Trades trades;
    private final DeploymentAssignmentRepository assignments;
    private final DeploymentPlanWriter writer;
    private final ProblemBuilder problems;
    private final OptimizationJob optimizationJob;
    private final JobService jobs;
    private final DeploymentOptimizer optimizer;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate readWrite;

    DeploymentService(PlanVersions planVersions, Vessels vessels, Trades trades,
            DeploymentAssignmentRepository assignments, DeploymentPlanWriter writer, ProblemBuilder problems,
            OptimizationJob optimizationJob, JobService jobs, DeploymentOptimizer optimizer,
            PlatformTransactionManager transactionManager) {
        this.planVersions = planVersions;
        this.vessels = vessels;
        this.trades = trades;
        this.assignments = assignments;
        this.writer = writer;
        this.problems = problems;
        this.optimizationJob = optimizationJob;
        this.jobs = jobs;
        this.optimizer = optimizer;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.readWrite = new TransactionTemplate(transactionManager);
    }

    /**
     * The deployment plan ordered by month, vessel IMO number and trade code.
     *
     * @param period only this month; {@code null} for all
     * @throws NotFoundException when the version does not exist
     */
    public List<AssignmentView> list(long planVersionId, Period period) {
        return readOnly.execute(_ -> {
            if (planVersions.findById(planVersionId).isEmpty()) {
                throw notFound(planVersionId);
            }
            Map<Long, VesselView> vesselsById = vessels.list().stream()
                    .collect(Collectors.toMap(VesselView::id, Function.identity()));
            Map<Long, TradeView> tradesById = trades.list().stream()
                    .collect(Collectors.toMap(TradeView::id, Function.identity()));
            return assignments.find(planVersionId, period).stream()
                    .map(row -> view(row, vesselsById, tradesById))
                    .sorted(Comparator.comparing(AssignmentView::period)
                            .thenComparing(AssignmentView::vesselImoNumber)
                            .thenComparing(AssignmentView::tradeCode))
                    .toList();
        });
    }

    /**
     * Replaces every assignment of the months in {@code input} and rewrites their {@code CAP_CEU} (INV-D3).
     * All or nothing.
     *
     * @throws NotFoundException when the version does not exist
     * @throws PlanVersionNotDraftException when it is {@code CONFIRMED} (INV-D2)
     * @throws ValidationFailedException with every violation, INV-D1 included
     */
    public void replace(long planVersionId, List<AssignmentInput> input, String actor) {
        Objects.requireNonNull(actor, "actor");
        readWrite.executeWithoutResult(_ -> {
            PlanVersionView version = planVersions.lockDraft(planVersionId);
            if (input == null || input.isEmpty()) {
                throw ValidationFailedException.at("assignments", "must contain at least one assignment");
            }
            List<AssignmentChecks.Candidate> candidates = input.stream()
                    .map(line -> line == null ? null : new AssignmentChecks.Candidate(
                            line.period(), line.vesselImoNumber(), line.tradeCode(), line.voyages()))
                    .toList();
            AssignmentChecks.Outcome outcome = AssignmentChecks.check(candidates,
                    AssignmentChecks.Rules.forRequest(version.fiscalYear(), vessels.list(), trades.list()));
            if (!outcome.isValid()) {
                throw new ValidationFailedException(outcome.violations());
            }
            Set<Period> periods = new LinkedHashSet<>();
            for (AssignmentInput line : input) {
                periods.add(line.period());
            }
            writer.replace(planVersionId, periods, outcome.assignments(), DeploymentSource.MANUAL, actor);
        });
    }

    /**
     * Checks the request, builds the problem and starts an {@code OPTIMIZE_DEPLOYMENT} job with the configured
     * optimizer. Checks in this order: the version exists, it is a {@code DRAFT}, the periods, the FX rates.
     *
     * @return the job as {@code QUEUED}
     * @throws NotFoundException when the version does not exist
     * @throws PlanVersionNotDraftException when it is {@code CONFIRMED} (INV-D2)
     * @throws ValidationFailedException at {@code periods} or {@code periods[i]}
     * @throws com.example.bpp.shared.FxRateMissingException when a line of the margin has no FX rate
     */
    public JobView startOptimization(long planVersionId, List<Period> periods, String actor) {
        return startOptimization(planVersionId, periods, actor, optimizer);
    }

    /** {@link #startOptimization(long, List, String)} with a given optimizer; tests pass their own. */
    JobView startOptimization(long planVersionId, List<Period> periods, String actor, DeploymentOptimizer with) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(with, "with");
        DeploymentProblem problem = readOnly.execute(_ -> {
            PlanVersionView version = planVersions.findById(planVersionId).orElseThrow(() -> notFound(planVersionId));
            if (!version.isDraft()) {
                throw notDraft(version);
            }
            return problems.build(version, checkPeriods(periods, version.fiscalYear()));
        });
        List<Period> planned = problem.periods().stream().map(DeploymentProblem.PeriodDays::period).toList();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("planVersionId", planVersionId);
        params.put("periods", planned.stream().map(Period::toString).toList());
        return jobs.submit(JobType.OPTIMIZE_DEPLOYMENT, actor, params,
                context -> optimizationJob.run(context, planVersionId, problem, with));
    }

    /** The months in ascending order, or every violation. */
    private static List<Period> checkPeriods(List<Period> periods, int fiscalYear) {
        if (periods == null || periods.isEmpty()) {
            throw ValidationFailedException.at("periods", "must contain at least one period");
        }
        if (periods.size() > MAX_OPTIMIZED_PERIODS) {
            throw ValidationFailedException.at("periods", "must contain at most " + MAX_OPTIMIZED_PERIODS + " periods");
        }
        List<Violation> violations = new ArrayList<>();
        Map<Period, Integer> firstIndex = new HashMap<>();
        for (int i = 0; i < periods.size(); i++) {
            Period period = periods.get(i);
            String at = "periods[" + i + "]";
            if (period == null) {
                violations.add(Violation.at(at, "is required"));
            } else if (period.year() != fiscalYear) {
                violations.add(Violation.at(at, "must be in fiscal year " + fiscalYear));
            } else {
                Integer first = firstIndex.putIfAbsent(period, i);
                if (first != null) {
                    violations.add(Violation.at(at, "repeats periods[" + first + "]"));
                }
            }
        }
        if (!violations.isEmpty()) {
            throw new ValidationFailedException(violations);
        }
        return periods.stream().sorted().toList();
    }

    private static AssignmentView view(AssignmentRow row, Map<Long, VesselView> vessels, Map<Long, TradeView> trades) {
        return new AssignmentView(row.period(), vessels.get(row.vesselId()).imoNumber(), trades.get(row.tradeId()).code(),
                row.voyages(), row.capacityCeu(), DeploymentSource.valueOf(row.source()));
    }

    private static NotFoundException notFound(long planVersionId) {
        return new NotFoundException("Plan version", planVersionId);
    }

    private static PlanVersionNotDraftException notDraft(PlanVersionView version) {
        return new PlanVersionNotDraftException("Plan version " + version.code()
                + " is CONFIRMED. Copy it to a new version to make changes.");
    }
}
