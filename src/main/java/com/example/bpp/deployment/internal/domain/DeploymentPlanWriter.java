package com.example.bpp.deployment.internal.domain;

import com.example.bpp.deployment.internal.domain.AssignmentChecks.CheckedAssignment;
import com.example.bpp.deployment.internal.persistence.DeploymentAssignmentRepository;
import com.example.bpp.deployment.internal.persistence.DeploymentAssignmentRepository.AssignmentRow;
import com.example.bpp.planning.PlanCapacity;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The one place that writes the deployment plan. Replaces every assignment of the given months and rewrites
 * {@code CAP_CEU} through the planning API in the caller's transaction (INV-D3). The caller holds the
 * version's row lock ({@link PlanVersions#lockDraft}, INV-D2) and has checked the assignments.
 */
@Component
class DeploymentPlanWriter {

    private final DeploymentAssignmentRepository assignments;
    private final PlanVersions planVersions;
    private final Clock clock;

    DeploymentPlanWriter(DeploymentAssignmentRepository assignments, PlanVersions planVersions, Clock clock) {
        this.assignments = assignments;
        this.planVersions = planVersions;
        this.clock = clock;
    }

    /**
     * @param checked assignments of the given months only; those with zero voyages are not stored
     * @return the number of stored assignments
     */
    int replace(long planVersionId, Collection<Period> periods, List<CheckedAssignment> checked,
            DeploymentSource source, String actor) {
        List<AssignmentRow> before = assignments.findInPeriods(planVersionId, periods);
        assignments.deleteInPeriods(planVersionId, periods);
        List<AssignmentRow> rows = new ArrayList<>();
        for (CheckedAssignment assignment : checked) {
            if (assignment.voyages().signum() > 0) {
                rows.add(new AssignmentRow(assignment.period(), assignment.vessel().id(), assignment.trade().id(),
                        assignment.voyages(), assignment.capacityCeu(), source.name()));
            }
        }
        assignments.insert(planVersionId, rows, actor, clock.instant());

        // INV-D3: every (month, trade) deployed before or after; one whose assignments are all gone gets 0.
        Map<CapacityKey, BigDecimal> capacity = new HashMap<>();
        for (AssignmentRow row : before) {
            capacity.put(new CapacityKey(row.period(), row.tradeId()), BigDecimal.ZERO);
        }
        for (AssignmentRow row : rows) {
            capacity.merge(new CapacityKey(row.period(), row.tradeId()), row.capacityCeu(), BigDecimal::add);
        }
        List<PlanCapacity> lines = capacity.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(CapacityKey::period)
                        .thenComparingLong(CapacityKey::tradeId)))
                .map(entry -> new PlanCapacity(entry.getKey().period(), entry.getKey().tradeId(), entry.getValue()))
                .toList();
        planVersions.rewriteCapacity(planVersionId, lines, actor);
        return rows.size();
    }

    private record CapacityKey(Period period, long tradeId) {}
}
