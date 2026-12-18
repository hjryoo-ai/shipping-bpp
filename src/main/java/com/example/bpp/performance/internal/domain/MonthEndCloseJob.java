package com.example.bpp.performance.internal.domain;

import com.example.bpp.performance.internal.persistence.CloseSnapshotRepository;
import com.example.bpp.performance.internal.persistence.CloseSnapshotRepository.FrozenKpi;
import com.example.bpp.performance.internal.persistence.CloseSnapshotRepository.FrozenVariance;
import com.example.bpp.performance.internal.persistence.PeriodCloseRepository;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.AuditLog;
import com.example.bpp.platform.JobContext;
import com.example.bpp.platform.JobStatus;
import com.example.bpp.shared.DomainException;
import com.example.bpp.shared.Period;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The body of a {@code MONTH_END_CLOSE} job ({@code docs/05-integration-batch.md} section 5). Runs on the
 * job's virtual thread after the {@code CLOSING} row is committed.
 *
 * <p>One transaction: lock the job's {@code CLOSING} row, check the preconditions again (INV-C2 to
 * INV-C5; INV-C4 before the variance is read), write {@code close_variance}, write {@code close_kpi} (six
 * KPIs per trade and six for all trades), set {@code CLOSED} and write the audit entry. When anything
 * fails, that transaction rolls back, so no snapshot is left, and a new transaction deletes the
 * {@code CLOSING} row: the month is open again (INV-C6).
 */
@Component
class MonthEndCloseJob {

    static final String DURATION_METRIC = "bpp.close.duration";
    static final String AUDIT_ACTION = "PERIOD_CLOSED";
    static final String AUDIT_ENTITY = "period_close";

    private static final Logger log = LoggerFactory.getLogger(MonthEndCloseJob.class);

    private final PeriodCloseRepository closes;
    private final CloseSnapshotRepository snapshots;
    private final ClosePreconditions preconditions;
    private final PlanVersions planVersions;
    private final AuditLog auditLog;
    private final MeterRegistry meterRegistry;
    private final TransactionTemplate transaction;
    private final Clock clock;

    MonthEndCloseJob(PeriodCloseRepository closes, CloseSnapshotRepository snapshots, ClosePreconditions preconditions,
            PlanVersions planVersions, AuditLog auditLog, MeterRegistry meterRegistry,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.closes = closes;
        this.snapshots = snapshots;
        this.preconditions = preconditions;
        this.planVersions = planVersions;
        this.auditLog = auditLog;
        this.meterRegistry = meterRegistry;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * @return the job result: {@code period}, {@code planVersionId}, {@code varianceRows}, {@code kpiRows}
     * @throws com.example.bpp.shared.ClosePreconditionsFailedException when a precondition no longer holds;
     *     the month is open again
     * @throws CloseFailedException for any other failure, with the month reopened when possible
     */
    Map<String, Object> run(JobContext job, Period period, long planVersionId) {
        Timer.Sample sample = Timer.start(meterRegistry);
        JobStatus outcome = JobStatus.FAILED;
        try {
            Map<String, Object> result = transaction.execute(_ -> close(job, period, planVersionId));
            outcome = JobStatus.SUCCEEDED;
            return result;
        } catch (RuntimeException | Error failure) {
            boolean reopened = reopen(job, period, failure);
            if (failure instanceof Error error) {
                throw error;
            }
            if (failure instanceof DomainException domain) {
                throw domain;
            }
            throw new CloseFailedException(period, reopened, failure);
        } finally {
            sample.stop(Timer.builder(DURATION_METRIC)
                    .description("Duration of month-end close jobs")
                    .tag("status", outcome.name())
                    .register(meterRegistry));
        }
    }

    private Map<String, Object> close(JobContext job, Period period, long planVersionId) {
        closes.lockClosing(period, job.jobId()).orElseThrow(() -> new IllegalStateException(
                "Period " + period + " has no CLOSING row of job " + job.jobId()));
        PlanVersionView version = planVersions.findById(planVersionId).orElseThrow(() -> new IllegalStateException(
                "Plan version " + planVersionId + " of the close of " + period + " does not exist"));

        List<VarianceLine> lines = preconditions.check(period, version);

        List<FrozenVariance> variance = lines.stream()
                .map(line -> new FrozenVariance(line.tradeId(), line.account().id(), line.planValue().number(),
                        line.actualValue().number()))
                .toList();
        snapshots.insertVariance(period, planVersionId, variance);

        List<KpiLine> kpiLines = new ArrayList<>(KpiAggregation.perTrade(lines));
        kpiLines.addAll(KpiAggregation.allTrades(lines));
        List<FrozenKpi> kpis = kpiLines.stream()
                .map(kpi -> new FrozenKpi(kpi.tradeId(), kpi.code().name(), kpi.planValue(), kpi.actualValue()))
                .toList();
        snapshots.insertKpis(period, planVersionId, kpis);

        if (!closes.markClosed(period, job.requestedBy(), clock.instant())) {
            throw new IllegalStateException("Period " + period + " was not CLOSING when the close finished");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("period", period.toString());
        result.put("planVersionId", planVersionId);
        result.put("varianceRows", variance.size());
        result.put("kpiRows", kpis.size());

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("planVersionId", planVersionId);
        detail.put("jobId", job.jobId().toString());
        detail.put("varianceRows", variance.size());
        detail.put("kpiRows", kpis.size());
        auditLog.record(job.requestedBy(), AUDIT_ACTION, AUDIT_ENTITY, period.toString(), detail);

        log.info("Closed {} against plan version {}: {} variance and {} KPI rows", period, planVersionId,
                variance.size(), kpis.size());
        return result;
    }

    /** Deletes the job's {@code CLOSING} row in a new transaction. False when that failed too. */
    private boolean reopen(JobContext job, Period period, Throwable failure) {
        try {
            transaction.executeWithoutResult(_ -> closes.deleteClosing(period, job.jobId()));
            log.warn("Month-end close of {} failed; the period is open again", period);
            return true;
        } catch (RuntimeException e) {
            failure.addSuppressed(e);
            log.error("Month-end close of {} failed and the period could not be reopened", period, e);
            return false;
        }
    }
}
