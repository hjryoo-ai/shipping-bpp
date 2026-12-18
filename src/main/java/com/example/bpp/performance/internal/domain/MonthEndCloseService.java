package com.example.bpp.performance.internal.domain;

import com.example.bpp.performance.internal.persistence.PeriodCloseRepository;
import com.example.bpp.performance.internal.persistence.PeriodCloseRepository.CloseRow;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobType;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.PeriodClosedException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.ValidationFailedException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code closePeriod} and {@code getClosing} ({@code docs/05-integration-batch.md} section 5). The
 * request is checked in a read-only transaction; then a short transaction submits the job and writes the
 * {@code CLOSING} row, from which on actuals of the month are rejected (INV-A2, INV-C6). The snapshot is
 * written by {@link MonthEndCloseJob}.
 */
@Service
public class MonthEndCloseService {

    private final PeriodCloseRepository closes;
    private final PlanVersions planVersions;
    private final ClosePreconditions preconditions;
    private final MonthEndCloseJob closeJob;
    private final JobService jobs;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate readWrite;

    MonthEndCloseService(PeriodCloseRepository closes, PlanVersions planVersions, ClosePreconditions preconditions,
            MonthEndCloseJob closeJob, JobService jobs, PlatformTransactionManager transactionManager) {
        this.closes = closes;
        this.planVersions = planVersions;
        this.preconditions = preconditions;
        this.closeJob = closeJob;
        this.jobs = jobs;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.readWrite = new TransactionTemplate(transactionManager);
    }

    /**
     * Starts the close of {@code period} against a plan version. Checks in this order: INV-C1, the plan
     * version exists, then every precondition of {@link ClosePreconditions}.
     *
     * @param actor the JWT {@code sub}; becomes the job's requester and {@code closed_by}
     * @return the job as {@code QUEUED}
     * @throws PeriodClosedException when the month is {@code CLOSING} or {@code CLOSED} (INV-C1), also when
     *     a concurrent request of the same month wrote its {@code CLOSING} row first
     * @throws ValidationFailedException at {@code planVersionId} when there is no such version
     * @throws com.example.bpp.shared.ClosePreconditionsFailedException with every violated precondition
     */
    public JobView start(Period period, long planVersionId, String actor) {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(actor, "actor");
        readOnly.executeWithoutResult(_ -> {
            closes.find(period).ifPresent(row -> {
                throw alreadyClosing(row);
            });
            PlanVersionView version = planVersions.findById(planVersionId)
                    .orElseThrow(() -> ValidationFailedException.at("planVersionId",
                            "Unknown plan version " + planVersionId));
            preconditions.check(period, version);
        });

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("period", period.toString());
        params.put("planVersionId", planVersionId);
        return readWrite.execute(_ -> {
            JobView job = jobs.submit(JobType.MONTH_END_CLOSE, actor, params,
                    context -> closeJob.run(context, period, planVersionId));
            if (!closes.insertClosing(period, planVersionId, job.id())) {
                // Rolls back the job row too, so the job never starts.
                throw new PeriodClosedException("Period " + period + " is being closed or is already closed");
            }
            return job;
        });
    }

    /** The close state; {@code OPEN} when the month has no row. */
    public ClosingView find(Period period) {
        Objects.requireNonNull(period, "period");
        return readOnly.execute(_ -> closes.find(period)
                .map(row -> new ClosingView(row.period(), row.status(), row.planVersionId(), row.closedBy(),
                        row.closedAt()))
                .orElseGet(() -> ClosingView.open(period)));
    }

    private static PeriodClosedException alreadyClosing(CloseRow row) {
        return switch (row.status()) {
            case CLOSED -> new PeriodClosedException("Period " + row.period() + " is already closed");
            case CLOSING -> new PeriodClosedException("Period " + row.period() + " is being closed"
                    + (row.jobId() == null ? "" : " by job " + row.jobId()));
            case OPEN -> throw new IllegalStateException("period_close never stores OPEN");
        };
    }
}
